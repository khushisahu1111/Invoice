/*
 * Invoice Checker front end. Plain JavaScript, no framework.
 * Security rule: invoice data is untrusted, so the DOM is built only with createElement + textContent / value.
 * No HTML strings are ever parsed into the page.
 */
(function () {
  "use strict";

  var MAX_BYTES = 10 * 1024 * 1024;
  var ALLOWED_EXTENSIONS = ["pdf", "png", "jpg", "jpeg", "webp"];
  var NON_OVERRIDABLE = ["NOT_AN_INVOICE", "MULTIPLE_INVOICES", "MISSING_REQUIRED", "UNREADABLE_AMOUNT", "UNREADABLE_DATE"];
  var NETWORK_ERROR = "Could not reach the server. Check your connection and try again.";
  var MIN_REASON = 10;
  var STAMP_MS = 1600;

  var FIELD_ROWS = [
    ["vendorName", "Vendor"],
    ["vendorVatNumber", "Vendor VAT number"],
    ["vendorAddress", "Vendor address"],
    ["customerName", "Customer"],
    ["invoiceNumber", "Invoice number"],
    ["purchaseOrderNumber", "PO number"],
    ["invoiceDate", "Invoice date"],
    ["dueDate", "Due date"],
    ["currency", "Currency"],
    ["subtotal", "Subtotal"],
    ["vatAmount", "VAT"],
    ["total", "Total"]
  ];
  var DATE_FIELDS = ["invoiceDate", "dueDate"];
  var LINE_COLUMNS = [
    ["description", "description"],
    ["quantity", "quantity"],
    ["unitPrice", "unit price"],
    ["vatRate", "VAT %"],
    ["lineTotal", "line total"]
  ];
  var SEVERITY = {
    BLOCK: { icon: "✖", cls: "sev-block", label: "Blocking problem: " },
    REVIEW: { icon: "⚠", cls: "sev-review", label: "Needs review: " },
    INFO: { icon: "ℹ", cls: "sev-info", label: "Information: " }
  };
  var MONTHS = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];

  var state = {
    file: null, fileName: null, previewUrl: null,
    result: null, extraction: null, stale: false, busy: false, disapproving: false
  };

  // ---------------------------------------------------------------- helpers

  function $(id) { return document.getElementById(id); }

  /** el("p", {class: "x", text: "hi", onclick: fn}, child1, "text", ...) */
  function el(tag, attrs) {
    var node = document.createElement(tag);
    var a = attrs || {};
    Object.keys(a).forEach(function (key) {
      var v = a[key];
      if (v === null || v === undefined || v === false) { return; }
      if (key === "class") { node.className = v; }
      else if (key === "text") { node.textContent = v; }
      else if (key.indexOf("on") === 0 && typeof v === "function") { node.addEventListener(key.slice(2), v); }
      else if (key === "value" || key === "checked" || key === "disabled" || key === "hidden") { node[key] = v; }
      else { node.setAttribute(key, v === true ? "" : String(v)); }
    });
    for (var i = 2; i < arguments.length; i++) {
      var child = arguments[i];
      if (child === null || child === undefined || child === false) { continue; }
      node.appendChild(typeof child === "string" ? document.createTextNode(child) : child);
    }
    return node;
  }

  function clear(node) {
    while (node.firstChild) { node.removeChild(node.firstChild); }
  }

  /** Money string → integer pence, or null. Same leniency as the server: £, GBP, commas, spaces, (12.00). */
  function toPence(str) {
    if (str === null || str === undefined) { return null; }
    var s = String(str).replace(/£/g, "").replace(/GBP/g, "").replace(/,/g, "").replace(/\s+/g, "");
    if (/^\(.+\)$/.test(s)) { s = "-" + s.slice(1, -1); }
    if (!/^-?\d+(\.\d+)?$/.test(s)) { return null; }
    return Math.round(parseFloat(s) * 100);
  }

  function penceToMoney(p) {
    var abs = Math.abs(p) / 100;
    var text = abs.toLocaleString("en-GB", { minimumFractionDigits: 2, maximumFractionDigits: 2 });
    return (p < 0 ? "-£" : "£") + text;
  }

  /** "1234.5" → "£1,234.50"; unreadable values are shown as they are; null → "–". */
  function formatMoney(str) {
    if (str === null || str === undefined || str === "") { return "–"; }
    var p = toPence(str);
    return p === null ? String(str) : penceToMoney(p);
  }

  /** "2026-11-16" → "16 Nov 2026"; anything else is shown as it is. */
  function formatDate(iso) {
    if (!iso) { return "–"; }
    var m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(iso);
    if (!m || +m[2] < 1 || +m[2] > 12) { return String(iso); }
    return (+m[3]) + " " + MONTHS[+m[2] - 1] + " " + m[1];
  }

  function formatDateTime(isoInstant) {
    if (!isoInstant) { return "–"; }
    var d = new Date(isoInstant);
    if (isNaN(d.getTime())) { return String(isoInstant); }
    return d.toLocaleString("en-GB", { day: "numeric", month: "short", year: "numeric", hour: "2-digit", minute: "2-digit" });
  }

  function todayText() {
    return new Date().toLocaleDateString("en-GB", { day: "numeric", month: "short", year: "numeric" });
  }

  function plural(n, one, many) { return n + " " + (n === 1 ? one : many); }

  function fieldInputId(name) {
    var m = /^lineItems\[(\d+)\]\.(\w+)$/.exec(name);
    return m ? "line-" + m[1] + "-" + m[2] : "field-" + name;
  }

  function prefersReducedMotion() {
    return window.matchMedia && window.matchMedia("(prefers-reduced-motion: reduce)").matches;
  }

  function sizeText(bytes) {
    return bytes >= 1024 * 1024 ? (bytes / 1024 / 1024).toFixed(1) + " MB" : Math.max(1, Math.round(bytes / 1024)) + " KB";
  }

  // ---------------------------------------------------------------- API

  function request(method, url, body, isForm) {
    var options = { method: method, headers: { "Accept": "application/json" } };
    if (body !== undefined) {
      if (isForm) { options.body = body; }
      else { options.headers["Content-Type"] = "application/json"; options.body = JSON.stringify(body); }
    }
    return fetch(url, options).then(function (res) {
      var type = res.headers.get("Content-Type") || "";
      var parse = type.indexOf("json") >= 0 ? res.json().catch(function () { return null; }) : Promise.resolve(null);
      return parse.then(function (data) {
        if (!res.ok) {
          throw {
            status: res.status,
            error: (data && data.error) || ("Something went wrong (HTTP " + res.status + "). Please try again."),
            result: data && data.result ? data.result : null
          };
        }
        return data;
      });
    }, function () {
      throw { status: 0, error: NETWORK_ERROR, result: null };
    });
  }

  var api = {
    extract: function (file) {
      var form = new FormData();
      form.append("file", file);
      return request("POST", "/api/invoices/extract", form, true);
    },
    validate: function (extraction, fileName) {
      var q = fileName ? "?fileName=" + encodeURIComponent(fileName) : "";
      return request("POST", "/api/invoices/validate" + q, extraction);
    },
    confirm: function (body) { return request("POST", "/api/invoices/confirm", body); },
    disapprove: function (body) { return request("POST", "/api/invoices/disapprove", body); },
    history: function () { return request("GET", "/api/invoices"); }
  };

  // ---------------------------------------------------------------- messages

  function showError(message) { $("error").textContent = message || ""; }
  function clearError() { showError(""); }

  var toastTimer = null;
  function showToast(message, kind) {
    var t = $("toast");
    t.textContent = message;
    t.className = "toast" + (kind === "disapproved" ? " toast-disapproved" : "");
    t.hidden = false;
    clearTimeout(toastTimer);
    toastTimer = setTimeout(function () { t.hidden = true; }, 6000);
  }

  function setBusy(busy) {
    state.busy = busy;
    $("loading").hidden = !(busy && state.reading);
    $("read-btn").disabled = busy || !state.file;
    $("file-input").disabled = busy;
    $("recheck-btn").disabled = busy;
    $("download-btn").disabled = busy;
    updateDecisionControls();
  }

  // ---------------------------------------------------------------- upload + preview

  function selectFile(file) {
    $("upload-error").textContent = "";
    clearError();
    if (!file) { return; }
    var ext = (file.name.split(".").pop() || "").toLowerCase();
    if (ALLOWED_EXTENSIONS.indexOf(ext) < 0) {
      rejectFile("Only PDF, PNG, JPEG or WEBP files are supported.");
      return;
    }
    if (file.size > MAX_BYTES) {
      rejectFile("This file is larger than 10 MB. Please choose a smaller file.");
      return;
    }
    if (file.size === 0) {
      rejectFile("This file is empty. Please choose another file.");
      return;
    }
    state.file = file;
    state.fileName = file.name;
    $("file-name").textContent = "Selected: " + file.name + " (" + sizeText(file.size) + ")";
    $("read-btn").disabled = state.busy;
    showPreview(file, ext);
    resetResult();
  }

  function rejectFile(message) {
    state.file = null;
    state.fileName = null;
    $("file-name").textContent = "";
    $("upload-error").textContent = message;
    $("read-btn").disabled = true;
  }

  function showPreview(file, ext) {
    if (state.previewUrl) { URL.revokeObjectURL(state.previewUrl); }
    state.previewUrl = URL.createObjectURL(file);
    var area = $("preview-area");
    clear(area);
    if (ext === "pdf") {
      area.appendChild(el("iframe", { src: state.previewUrl, title: "Preview of " + file.name }));
    } else {
      area.appendChild(el("img", { src: state.previewUrl, alt: "Preview of " + file.name }));
    }
  }

  function readInvoice() {
    if (!state.file || state.busy) { return; }
    clearError();
    state.reading = true;
    setBusy(true);
    api.extract(state.file)
      .then(renderResult)
      .catch(function (err) { showError(err.error || NETWORK_ERROR); })
      .then(function () { state.reading = false; setBusy(false); });
  }

  // ---------------------------------------------------------------- result

  function resetResult() {
    state.result = null;
    state.extraction = null;
    state.stale = false;
    state.disapproving = false;
    clear($("status-banner"));
    $("status-banner").className = "banner";
    $("stamp").hidden = true;
    $("result-content").hidden = true;
    $("result-empty").hidden = false;
  }

  function renderResult(result) {
    state.result = result;
    state.extraction = JSON.parse(JSON.stringify(result.extraction));
    state.stale = false;
    state.disapproving = false;
    if (result.fileName) { state.fileName = result.fileName; }
    $("result-empty").hidden = true;
    $("result-content").hidden = false;
    $("stamp").hidden = true;
    $("ack-checkbox").checked = false;
    $("override-reason").value = "";
    $("disapprove-reason").value = "";
    renderBanner(result);
    renderChecks(result.checks || []);
    renderDuplicates(result.duplicates || []);
    renderFields();
    renderLineItems();
    renderTotals();
    renderActions();
  }

  function countBy(checks, sev) { return checks.filter(function (c) { return c.severity === sev; }).length; }

  function renderBanner(result) {
    var banner = $("status-banner");
    clear(banner);
    var checks = result.checks || [];
    var icon, title, subtitle, cls;
    if (result.status === "READY") {
      cls = "banner-ready"; icon = "✔"; title = "Ready to approve";
      subtitle = "All checks passed. Glance over it, then approve or disapprove.";
    } else if (result.status === "REVIEW") {
      cls = "banner-review"; icon = "⚠"; title = "Needs review";
      subtitle = plural(countBy(checks, "REVIEW"), "item needs", "items need") + " a human look before you decide.";
    } else {
      cls = "banner-blocked"; icon = "✖"; title = "Blocked, do not pay";
      subtitle = plural(countBy(checks, "BLOCK"), "problem", "problems") + " must be fixed or overridden.";
    }
    var meta = state.fileName ? "Read from " + state.fileName : null;
    if (meta && typeof result.processingMs === "number") {
      meta += " in " + (result.processingMs / 1000).toFixed(1) + " s";
    }
    banner.className = "banner " + cls;
    banner.appendChild(el("span", { class: "banner-icon", "aria-hidden": "true", text: icon }));
    banner.appendChild(el("p", { class: "banner-title", text: title }));
    banner.appendChild(el("p", { class: "banner-subtitle", text: subtitle }));
    if (meta) { banner.appendChild(el("p", { class: "banner-meta", text: meta })); }
  }

  function renderChecks(checks) {
    var list = $("checks");
    var counts = $("check-counts");
    clear(list);
    clear(counts);
    var b = countBy(checks, "BLOCK"), r = countBy(checks, "REVIEW"), n = countBy(checks, "INFO");
    if (b) { counts.appendChild(el("span", { class: "count count-block", text: plural(b, "blocking", "blocking") })); }
    if (r) { counts.appendChild(el("span", { class: "count count-review", text: r + " to review" })); }
    if (n) { counts.appendChild(el("span", { class: "count count-info", text: plural(n, "note", "notes") })); }
    if (checks.length === 0) {
      counts.appendChild(el("span", { class: "count count-none", text: "All clear" }));
      list.appendChild(el("li", { class: "no-problems", text: "No problems found." }));
      return;
    }
    checks.forEach(function (c) {
      var sev = SEVERITY[c.severity] || SEVERITY.INFO;
      var hasField = c.fields && c.fields.length > 0;
      var item = hasField
        ? el("button", { type: "button", class: "check " + sev.cls, onclick: function () { focusField(c.fields[0]); } })
        : el("div", { class: "check " + sev.cls });
      item.appendChild(el("span", { class: "check-icon", "aria-hidden": "true", text: sev.icon }));
      item.appendChild(el("span", { class: "check-text" },
        el("span", { class: "visually-hidden", text: sev.label }), c.message || c.code));
      if (hasField) { item.appendChild(el("span", { class: "check-go", "aria-hidden": "true", text: "Show field" })); }
      list.appendChild(el("li", null, item));
    });
  }

  function focusField(name) {
    var input = $(fieldInputId(name));
    if (!input) { return; }
    input.scrollIntoView({ block: "center", behavior: prefersReducedMotion() ? "auto" : "smooth" });
    input.focus({ preventScroll: true });
  }

  function renderDuplicates(duplicates) {
    var box = $("duplicates");
    clear(box);
    if (duplicates.length === 0) { return; }
    var tbody = el("tbody");
    duplicates.forEach(function (d) {
      tbody.appendChild(el("tr", null,
        el("td", { text: d.vendorName || "–" }),
        el("td", { text: d.invoiceNumber || "–" }),
        el("td", { text: formatDate(d.invoiceDate) }),
        el("td", { text: formatMoney(d.total) }),
        el("td", { text: formatDateTime(d.confirmedAt) }),
        el("td", { text: d.matchType || "–" })));
    });
    box.appendChild(el("div", { class: "duplicates-box" },
      el("h4", { text: "Possible duplicate of" }),
      el("div", { class: "table-scroll" },
        el("table", { class: "data-table" },
          el("thead", null, el("tr", null,
            el("th", { scope: "col", text: "Vendor" }),
            el("th", { scope: "col", text: "Invoice no." }),
            el("th", { scope: "col", text: "Date" }),
            el("th", { scope: "col", text: "Total" }),
            el("th", { scope: "col", text: "Approved" }),
            el("th", { scope: "col", text: "Match" }))),
          tbody))));
  }

  /** Field name → "block" | "review", from the current result's checks (BLOCK wins). */
  function highlightMap() {
    var map = {};
    ((state.result && state.result.checks) || []).forEach(function (c) {
      var level = c.severity === "BLOCK" ? "block" : c.severity === "REVIEW" ? "review" : null;
      if (!level) { return; }
      (c.fields || []).forEach(function (f) {
        if (map[f] !== "block") { map[f] = level; }
      });
    });
    return map;
  }

  function rowFlag(level) {
    if (!level) { return null; }
    return el("span", { class: "row-flag" },
      el("span", { "aria-hidden": "true", text: level === "block" ? "✖" : "⚠" }),
      el("span", { class: "visually-hidden", text: level === "block" ? " (blocking problem)" : " (needs review)" }));
  }

  function confidenceBadge(confidence, edited) {
    if (edited) { return el("span", { class: "badge badge-edited", text: "Edited" }); }
    var c = confidence || "LOW";
    return el("span", { class: "badge badge-" + c.toLowerCase(), text: c.charAt(0) + c.slice(1).toLowerCase() });
  }

  function ensureField(name) {
    var f = state.extraction[name];
    if (!f) {
      f = { value: null, confidence: "LOW", sourceText: null, edited: false };
      state.extraction[name] = f;
    }
    return f;
  }

  function renderFields() {
    var tbody = $("fields-body");
    clear(tbody);
    var hl = highlightMap();
    FIELD_ROWS.forEach(function (row) {
      var name = row[0], label = row[1];
      var f = ensureField(name);
      var inputId = fieldInputId(name);
      var badgeCell = el("td", null, confidenceBadge(f.confidence, f.edited));
      var input = el("input", {
        type: "text",
        id: inputId,
        value: f.value === null || f.value === undefined ? "" : String(f.value),
        placeholder: DATE_FIELDS.indexOf(name) >= 0 ? "yyyy-mm-dd" : "not found",
        autocomplete: "off",
        oninput: function (ev) { onFieldEdit({ kind: "field", name: name }, ev.target.value, badgeCell); }
      });
      tbody.appendChild(el("tr", { class: hl[name] ? "hl-" + hl[name] : null, "data-field": name },
        el("th", { scope: "row" }, el("label", { for: inputId, text: label }), rowFlag(hl[name])),
        el("td", null, input),
        badgeCell,
        el("td", null, el("span", { class: "source", text: f.sourceText ? f.sourceText : "–" }))));
    });
  }

  function renderLineItems() {
    var tbody = $("lines-body");
    clear(tbody);
    var lines = state.extraction.lineItems || [];
    state.extraction.lineItems = lines;
    $("lines-count").textContent = lines.length ? plural(lines.length, "line", "lines") + " read" : "";
    var hl = highlightMap();
    if (lines.length === 0) {
      tbody.appendChild(el("tr", null, el("td", { colspan: "7", class: "muted", text: "No line items were found." })));
      return;
    }
    lines.forEach(function (item, i) {
      var level = hl["lineItems[" + i + "].lineTotal"];
      var badgeCell = el("td", null, confidenceBadge(item.confidence, item.edited));
      var tr = el("tr", { class: level ? "hl-" + level : null },
        el("td", null, String(i + 1), rowFlag(level)));
      LINE_COLUMNS.forEach(function (col) {
        var key = col[0];
        var v = item[key];
        tr.appendChild(el("td", null, el("input", {
          type: "text",
          id: "line-" + i + "-" + key,
          "aria-label": "Line " + (i + 1) + " " + col[1],
          value: v === null || v === undefined ? "" : String(v),
          autocomplete: "off",
          oninput: function (ev) { onFieldEdit({ kind: "line", index: i, key: key }, ev.target.value, badgeCell); }
        })));
      });
      tr.appendChild(badgeCell);
      tbody.appendChild(tr);
    });
  }

  /** A clerk edit: mark it edited + HIGH, make the result stale, and block Approve until Re-check. */
  function onFieldEdit(path, rawValue, badgeCell) {
    var value = rawValue.trim() === "" ? null : rawValue;
    if (path.kind === "field") {
      var f = ensureField(path.name);
      f.value = value;
      f.edited = true;
      f.confidence = "HIGH";
    } else {
      var item = state.extraction.lineItems[path.index];
      item[path.key] = value;
      item.edited = true;
      item.confidence = "HIGH";
    }
    clear(badgeCell);
    badgeCell.appendChild(confidenceBadge("HIGH", true));
    state.stale = true;
    $("stale-note").hidden = false;
    renderTotals();
    updateDecisionControls();
  }

  function renderTotals() {
    var box = $("totals");
    clear(box);
    var e = state.extraction;
    var lines = e.lineItems || [];
    var linePence = lines.map(function (li) { return toPence(li.lineTotal); });
    var linesSum = lines.length > 0 && linePence.every(function (p) { return p !== null; })
      ? linePence.reduce(function (a, b) { return a + b; }, 0) : null;
    var sub = toPence(e.subtotal && e.subtotal.value);
    var vat = toPence(e.vatAmount && e.vatAmount.value);
    var total = toPence(e.total && e.total.value);
    var subPlusVat = sub !== null && vat !== null ? sub + vat : null;
    var show = function (p) { return p === null ? "–" : penceToMoney(p); };

    var dl = el("dl", { class: "ledger" });
    [["Line items add up to", linesSum, ""], ["Subtotal", sub, ""], ["VAT", vat, ""],
     ["Subtotal + VAT", subPlusVat, "sum"], ["Total on the invoice", total, ""]]
      .forEach(function (row) {
        dl.appendChild(el("dt", { class: row[2] || null, text: row[0] }));
        dl.appendChild(el("dd", { class: row[2] || null, text: show(row[1]) }));
      });
    box.appendChild(dl);

    var results = el("ul", { class: "totals-results" });
    results.appendChild(totalsMark("Line items match the subtotal", linesSum, sub));
    results.appendChild(totalsMark("Subtotal + VAT matches the total", subPlusVat, total));
    box.appendChild(results);
  }

  function totalsMark(label, a, b) {
    if (a === null || b === null) {
      return el("li", null, el("span", { class: "mark", "aria-hidden": "true", text: "–" }), label + ": can’t compare, a value is missing");
    }
    var ok = Math.abs(a - b) <= 2; // same 2p tolerance as the server
    return el("li", { class: ok ? "ok" : "bad" },
      el("span", { class: "mark", "aria-hidden": "true", text: ok ? "✓" : "✖" }),
      label + (ok ? "" : " (off by " + penceToMoney(Math.abs(a - b)) + ")"));
  }

  function hasNonOverridable() {
    return ((state.result && state.result.checks) || []).some(function (c) {
      return c.severity === "BLOCK" && NON_OVERRIDABLE.indexOf(c.code) >= 0;
    });
  }

  // ---------------------------------------------------------------- the decision

  function renderActions() {
    var status = state.result.status;
    var fixFirst = status === "BLOCKED" && hasNonOverridable();
    $("stale-note").hidden = !state.stale;
    $("ack-row").hidden = status !== "REVIEW";
    $("override-row").hidden = status !== "BLOCKED" || fixFirst;
    $("fix-note").hidden = !fixFirst;
    $("confirm-btn").textContent = status === "BLOCKED" && !fixFirst ? "Override and approve" : "Approve";
    showDisapproveMode(state.disapproving);
  }

  function showDisapproveMode(on) {
    state.disapproving = on;
    $("approve-panel").hidden = on;
    $("disapprove-row").hidden = !on;
    updateDecisionControls();
  }

  function updateDecisionControls() {
    var hasResult = !!state.result;
    var approve = $("confirm-btn");
    if (!hasResult) {
      approve.disabled = true;
      $("disapprove-btn").disabled = true;
      $("disapprove-confirm-btn").disabled = true;
      return;
    }
    var status = state.result.status;
    var ok = !state.busy && !state.stale;
    if (status === "REVIEW") { ok = ok && $("ack-checkbox").checked; }
    if (status === "BLOCKED") {
      ok = ok && !hasNonOverridable() && $("override-reason").value.trim().length >= MIN_REASON;
    }
    approve.disabled = !ok;
    $("disapprove-btn").disabled = state.busy;
    $("disapprove-cancel-btn").disabled = state.busy;
    $("disapprove-confirm-btn").disabled = state.busy || $("disapprove-reason").value.trim().length < MIN_REASON;
  }

  /** Lands the stamp on the result, then clears the panel for the next invoice. */
  function stampAndReset(decision) {
    var stamp = $("stamp");
    clear(stamp);
    stamp.className = "stamp " + (decision === "DISAPPROVED" ? "stamp-disapproved" : "stamp-approved");
    stamp.appendChild(document.createTextNode(decision === "DISAPPROVED" ? "Disapproved" : "Approved"));
    stamp.appendChild(el("small", { text: todayText() }));
    stamp.hidden = false;
    if (!prefersReducedMotion()) {
      void stamp.offsetWidth; // restart the animation
      stamp.classList.add("thump");
    }
    return new Promise(function (resolve) {
      setTimeout(function () { resetResult(); resolve(); }, STAMP_MS);
    });
  }

  function approveInvoice() {
    if (!state.result || state.busy || state.stale) { return; }
    clearError();
    var status = state.result.status;
    var reason = $("override-reason").value.trim();
    var body = {
      extraction: state.extraction,
      fileName: state.fileName,
      acknowledged: status === "REVIEW" ? $("ack-checkbox").checked : false,
      overrideReason: status === "BLOCKED" && reason ? reason : null
    };
    setBusy(true);
    api.confirm(body)
      .then(function () {
        showToast("Approved and saved. Future uploads will be checked against it.", "approved");
        loadHistory();
        return stampAndReset("APPROVED");
      })
      .catch(function (err) {
        showError(err.error || NETWORK_ERROR);
        if (err.result) { renderResult(err.result); }
      })
      .then(function () { setBusy(false); });
  }

  function disapproveInvoice() {
    if (!state.result || state.busy) { return; }
    var reason = $("disapprove-reason").value.trim();
    if (reason.length < MIN_REASON) { return; }
    clearError();
    setBusy(true);
    api.disapprove({ extraction: state.extraction, fileName: state.fileName, reason: reason })
      .then(function () {
        showToast("Disapproved and recorded with your reason.", "disapproved");
        loadHistory();
        return stampAndReset("DISAPPROVED");
      })
      .catch(function (err) { showError(err.error || NETWORK_ERROR); })
      .then(function () { setBusy(false); });
  }

  // ---------------------------------------------------------------- other actions

  function recheck() {
    if (!state.extraction || state.busy) { return; }
    clearError();
    setBusy(true);
    api.validate(state.extraction, state.fileName)
      .then(renderResult)
      .catch(function (err) { showError(err.error || NETWORK_ERROR); })
      .then(function () { setBusy(false); });
  }

  function downloadJson() {
    if (!state.result) { return; }
    var data = {
      fileName: state.fileName,
      extraction: state.extraction,
      checks: state.result.checks,
      status: state.result.status
    };
    var blob = new Blob([JSON.stringify(data, null, 2)], { type: "application/json" });
    var url = URL.createObjectURL(blob);
    var a = el("a", { href: url, download: (state.fileName || "invoice") + ".checked.json" });
    document.body.appendChild(a);
    a.click();
    document.body.removeChild(a);
    setTimeout(function () { URL.revokeObjectURL(url); }, 1000);
  }

  // ---------------------------------------------------------------- history

  function loadHistory() {
    return api.history()
      .then(function (list) { renderHistory(list || []); })
      .catch(function (err) {
        var box = $("history-content");
        clear(box);
        $("history-summary").textContent = "";
        box.appendChild(el("p", { class: "inline-error", text: "Could not load the history: " + (err.error || NETWORK_ERROR) }));
      });
  }

  function renderHistory(list) {
    var box = $("history-content");
    clear(box);
    var disapproved = list.filter(function (inv) { return inv.decision === "DISAPPROVED"; }).length;
    var approved = list.length - disapproved;
    $("history-summary").textContent = list.length
      ? plural(list.length, "decision", "decisions") + " so far: " + approved + " approved, " + disapproved + " disapproved"
      : "";
    if (list.length === 0) {
      box.appendChild(el("p", { class: "history-empty", text: "No decisions yet. Approved and disapproved invoices will be listed here." }));
      return;
    }
    var tbody = el("tbody");
    list.forEach(function (inv) {
      var isNo = inv.decision === "DISAPPROVED";
      var status = inv.statusAtConfirm || "";
      tbody.appendChild(el("tr", null,
        el("td", { text: formatDateTime(inv.confirmedAt) }),
        el("td", { text: inv.vendorName || "–" }),
        el("td", { text: inv.invoiceNumber || "–" }),
        el("td", { text: formatDate(inv.invoiceDate) }),
        el("td", { text: formatMoney(inv.total) }),
        el("td", null, el("span", { class: "badge " + (isNo ? "badge-disapproved" : "badge-approved"), text: isNo ? "Disapproved" : "Approved" })),
        el("td", null, el("span", { class: "badge badge-" + status.toLowerCase(), text: status ? status.charAt(0) + status.slice(1).toLowerCase() : "–" })),
        el("td", { class: "reason-cell", text: (isNo ? inv.disapprovalReason : inv.overrideReason) || "–" })));
    });
    box.appendChild(el("div", { class: "table-scroll" },
      el("table", { class: "data-table", id: "history-table" },
        el("thead", null, el("tr", null,
          el("th", { scope: "col", text: "Decided" }),
          el("th", { scope: "col", text: "Vendor" }),
          el("th", { scope: "col", text: "Invoice no." }),
          el("th", { scope: "col", text: "Invoice date" }),
          el("th", { scope: "col", text: "Total" }),
          el("th", { scope: "col", text: "Decision" }),
          el("th", { scope: "col", text: "Tool’s status" }),
          el("th", { scope: "col", text: "Reason" }))),
        tbody)));
  }

  // ---------------------------------------------------------------- wiring

  function init() {
    var input = $("file-input");
    input.addEventListener("change", function () { selectFile(input.files && input.files[0]); });

    var zone = $("drop-zone");
    zone.addEventListener("dragover", function (ev) { ev.preventDefault(); zone.classList.add("drag-over"); });
    zone.addEventListener("dragleave", function () { zone.classList.remove("drag-over"); });
    zone.addEventListener("drop", function (ev) {
      ev.preventDefault();
      zone.classList.remove("drag-over");
      if (state.busy) { return; }
      var files = ev.dataTransfer && ev.dataTransfer.files;
      if (files && files.length > 0) { selectFile(files[0]); }
    });

    $("read-btn").addEventListener("click", readInvoice);
    $("recheck-btn").addEventListener("click", recheck);
    $("download-btn").addEventListener("click", downloadJson);
    $("confirm-btn").addEventListener("click", approveInvoice);
    $("disapprove-btn").addEventListener("click", function () {
      showDisapproveMode(true);
      $("disapprove-reason").focus();
    });
    $("disapprove-cancel-btn").addEventListener("click", function () {
      showDisapproveMode(false);
      $("disapprove-btn").focus();
    });
    $("disapprove-confirm-btn").addEventListener("click", disapproveInvoice);
    $("ack-checkbox").addEventListener("change", updateDecisionControls);
    $("override-reason").addEventListener("input", updateDecisionControls);
    $("disapprove-reason").addEventListener("input", updateDecisionControls);

    loadHistory();
  }

  init();
})();
