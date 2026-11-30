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
  var DUPLICATE_CODES = ["DUPLICATE_EXACT", "DUPLICATE_LIKELY", "POSSIBLE_DUPLICATE", "PREVIOUSLY_DISAPPROVED"];
  var NETWORK_ERROR = "Could not reach the server. Check your connection and try again.";
  var MIN_REASON = 10;
  var STAMP_MS = 1600;
  var SVG_NS = "http://www.w3.org/2000/svg";

  var FIELD_ROWS = [
    ["vendorName", "Supplier"],
    ["vendorVatNumber", "Supplier tax ID"],
    ["vendorAddress", "Supplier address"],
    ["supplierCountry", "Supplier country"],
    ["customerName", "Customer"],
    ["invoiceNumber", "Invoice number"],
    ["purchaseOrderNumber", "PO number"],
    ["invoiceDate", "Invoice date"],
    ["dueDate", "Due date"],
    ["currency", "Currency"],
    ["subtotal", "Subtotal"],
    ["discount", "Discount"],
    ["otherCharges", "Other charges"],
    ["vatAmount", "Tax total"],
    ["roundingAdjustment", "Rounding"],
    ["total", "Total"]
  ];
  var DATE_FIELDS = ["invoiceDate", "dueDate"];
  var LINE_COLUMNS = [
    ["description", "description"],
    ["quantity", "quantity"],
    ["unitPrice", "unit price"],
    ["discount", "discount"],
    ["vatRate", "tax rate"],
    ["lineTotal", "line total"]
  ];
  var SEVERITY = {
    BLOCK: { icon: "✖", cls: "sev-block", label: "Blocking problem: " },
    REVIEW: { icon: "⚠", cls: "sev-review", label: "Needs review: " },
    INFO: { icon: "ℹ", cls: "sev-info", label: "Information: " }
  };
  var MONTHS = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];
  var regionNames = (window.Intl && Intl.DisplayNames) ? new Intl.DisplayNames(["en"], { type: "region" }) : null;

  var state = {
    file: null, fileName: null, previewUrl: null, reading: false,
    result: null, extraction: null, stale: false, busy: false, disapproving: false, explainToken: 0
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

  function svg(tag, attrs) {
    var node = document.createElementNS(SVG_NS, tag);
    Object.keys(attrs || {}).forEach(function (k) { node.setAttribute(k, attrs[k]); });
    return node;
  }

  function clear(node) {
    while (node.firstChild) { node.removeChild(node.firstChild); }
  }

  function prefersReducedMotion() {
    return window.matchMedia && window.matchMedia("(prefers-reduced-motion: reduce)").matches;
  }

  /** Money string → number (keeps decimals), or null. Same leniency as the server for symbols and separators. */
  function toNumber(str) {
    if (str === null || str === undefined) { return null; }
    var s = String(str).replace(/[£€$¥₹]/g, "").replace(/\b[A-Z]{3}\b/g, "").replace(/\s+/g, "");
    if (/^\(?-?(\d{1,3}(\.\d{3})+,\d+|\d{1,3}(\.\d{3}){2,}|\d+,\d{1,2})\)?$/.test(s)) { s = s.replace(/\./g, "").replace(",", "."); }
    s = s.replace(/,/g, "");
    if (/^\(.+\)$/.test(s)) { s = "-" + s.slice(1, -1); }
    if (!/^-?\d+(\.\d+)?$/.test(s)) { return null; }
    return parseFloat(s);
  }

  /** Money string → integer cents (for exact sums), or null. */
  function toCents(str) {
    var n = toNumber(str);
    return n === null ? null : Math.round(n * 100);
  }

  function currencyCode() {
    var c = state.extraction && state.extraction.currency && state.extraction.currency.value;
    return c && /^[A-Za-z]{3}$/.test(c) ? c.toUpperCase() : null;
  }

  /** Amount in the invoice's currency, formatted by the browser: £1,234.50, ₹1,23,456.00, ¥86,976, €75.00. */
  function money(amount, currency) {
    if (amount === null || amount === undefined || isNaN(amount)) { return "–"; }
    var decimals = (String(amount).split(".")[1] || "").length;
    try {
      if (currency) {
        var fmt = new Intl.NumberFormat(currency === "INR" ? "en-IN" : "en-GB", { style: "currency", currency: currency });
        var usual = fmt.resolvedOptions().maximumFractionDigits;
        if (decimals > usual) {
          fmt = new Intl.NumberFormat(currency === "INR" ? "en-IN" : "en-GB",
            { style: "currency", currency: currency, maximumFractionDigits: Math.min(decimals, 4) });
        }
        return fmt.format(amount);
      }
    } catch (e) { /* unknown currency code: fall through */ }
    var plain = amount.toLocaleString("en-GB", { minimumFractionDigits: 2, maximumFractionDigits: Math.max(2, Math.min(decimals, 4)) });
    return currency ? currency + " " + plain : plain;
  }

  function formatMoney(str, currency) {
    if (str === null || str === undefined || str === "") { return "–"; }
    var n = toNumber(str);
    return n === null ? String(str) : money(n, currency === undefined ? currencyCode() : currency);
  }

  function centsToMoney(c) { return c === null ? "–" : money(c / 100, currencyCode()); }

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

  function sizeText(bytes) {
    return bytes >= 1024 * 1024 ? (bytes / 1024 / 1024).toFixed(1) + " MB" : Math.max(1, Math.round(bytes / 1024)) + " KB";
  }

  function countryName(code) {
    if (!code || !/^[A-Za-z]{2}$/.test(code) || !regionNames) { return null; }
    try { return regionNames.of(code.toUpperCase()); } catch (e) { return null; }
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
    explain: function (extraction, fileName) {
      return request("POST", "/api/invoices/explain", { extraction: extraction, fileName: fileName });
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
    $("scanner").hidden = !(busy && state.reading && state.previewUrl);
    $("read-btn").disabled = busy || !state.file;
    $("file-input").disabled = busy;
    $("recheck-btn").disabled = busy;
    $("download-btn").disabled = busy;
    updateDecisionControls();
  }

  // ---------------------------------------------------------------- pipeline

  function step(name, status, note) {
    var li = document.querySelector('#pipeline li[data-step="' + name + '"]');
    if (!li) { return; }
    li.className = status || "";
    li.querySelector(".step-note").textContent = note || "";
  }

  function resetPipeline() {
    ["upload", "read", "checks", "duplicates", "decision"].forEach(function (s) { step(s, "", ""); });
  }

  /** After a result: the checks and duplicate steps show what was actually found. */
  function finishPipeline(result) {
    var checks = result.checks || [];
    var problems = checks.filter(function (c) { return c.severity !== "INFO" && DUPLICATE_CODES.indexOf(c.code) < 0; });
    var blocking = problems.some(function (c) { return c.severity === "BLOCK"; });
    var dupes = checks.filter(function (c) { return DUPLICATE_CODES.indexOf(c.code) >= 0; });
    var dupBlock = dupes.some(function (c) { return c.severity === "BLOCK"; });
    var delay = prefersReducedMotion() ? 0 : 260;
    step("upload", "done", "");
    step("read", "done", "");
    setTimeout(function () {
      step("checks", problems.length === 0 ? "done" : blocking ? "fail" : "warn",
        problems.length === 0 ? "all passed" : plural(problems.length, "problem", "problems") + " found");
    }, delay);
    setTimeout(function () {
      step("duplicates", dupes.length === 0 ? "done" : dupBlock ? "fail" : "warn",
        dupes.length === 0 ? "none found" : plural(dupes.length, "match", "matches"));
    }, delay * 2);
    setTimeout(function () { step("decision", "active", "waiting for you"); }, delay * 3);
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
    resetPipeline();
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
    var scanner = $("scanner");
    clear(area);
    if (ext === "pdf") {
      area.appendChild(el("iframe", { src: state.previewUrl, title: "Preview of " + file.name }));
    } else {
      area.appendChild(el("img", { src: state.previewUrl, alt: "Preview of " + file.name }));
    }
    area.appendChild(scanner);
  }

  function readInvoice() {
    if (!state.file || state.busy) { return; }
    clearError();
    state.reading = true;
    resetPipeline();
    step("upload", "done", sizeText(state.file.size));
    step("read", "active", "");
    setBusy(true);
    // Bring the document and its scanner into view (the hero fills the top of the screen).
    var docCard = document.querySelector(".doc-card");
    if (docCard && docCard.getBoundingClientRect().top > 40) {
      docCard.scrollIntoView({ block: "start", behavior: prefersReducedMotion() ? "auto" : "smooth" });
    }
    api.extract(state.file)
      .then(function (result) { renderResult(result); finishPipeline(result); })
      .catch(function (err) {
        step("read", "fail", "failed");
        showError(err.error || NETWORK_ERROR);
      })
      .then(function () { state.reading = false; setBusy(false); });
  }

  // ---------------------------------------------------------------- result

  function resetResult() {
    state.result = null;
    state.extraction = null;
    state.stale = false;
    state.disapproving = false;
    state.explainToken++;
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
    renderTaxLines();
    renderLineItems();
    renderTotals();
    renderActions();
    loadExplanation();
  }

  function countBy(checks, sev) { return checks.filter(function (c) { return c.severity === sev; }).length; }

  function renderBanner(result) {
    var banner = $("status-banner");
    clear(banner);
    var checks = result.checks || [];
    var title, subtitle, cls, markPath;
    if (result.status === "READY") {
      cls = "banner-ready"; title = "Ready to approve"; markPath = "M22 36l9 9 18-19";
      subtitle = "All checks passed. Glance over it, then approve or disapprove.";
    } else if (result.status === "REVIEW") {
      cls = "banner-review"; title = "Needs review"; markPath = "M35 20v18M35 47v1";
      subtitle = plural(countBy(checks, "REVIEW"), "item needs", "items need") + " a human look before you decide.";
    } else {
      cls = "banner-blocked"; title = "Blocked, do not pay"; markPath = "M25 25l20 20M45 25L25 45";
      subtitle = plural(countBy(checks, "BLOCK"), "problem", "problems") + " must be fixed or overridden.";
    }
    var meta = state.fileName ? "Read from " + state.fileName : null;
    if (meta && typeof result.processingMs === "number") {
      meta += " in " + (result.processingMs / 1000).toFixed(1) + " s";
    }
    var country = countryName(result.extraction && result.extraction.supplierCountry && result.extraction.supplierCountry.value);
    var cur = result.extraction && result.extraction.currency && result.extraction.currency.value;
    if (meta && (country || cur)) { meta += ". " + [country, cur].filter(Boolean).join(", "); }

    var seal = svg("svg", { "class": "seal", viewBox: "0 0 70 70", "aria-hidden": "true", focusable: "false" });
    seal.appendChild(svg("circle", { "class": "ring", cx: "35", cy: "35", r: "31", stroke: "currentColor" }));
    seal.appendChild(svg("path", { "class": "mark", d: markPath, stroke: "currentColor" }));

    banner.className = "banner " + cls;
    var inner = el("div", { class: "banner-inner" },
      seal,
      el("p", { class: "banner-title", text: title }),
      el("p", { class: "banner-subtitle", text: subtitle }),
      meta ? el("p", { class: "banner-meta", text: meta }) : null);
    banner.appendChild(inner);
  }

  function renderChecks(checks) {
    var list = $("checks");
    var counts = $("check-counts");
    clear(list);
    clear(counts);
    var b = countBy(checks, "BLOCK"), r = countBy(checks, "REVIEW"), n = countBy(checks, "INFO");
    if (b) { counts.appendChild(el("span", { class: "count count-block", text: b + " blocking" })); }
    if (r) { counts.appendChild(el("span", { class: "count count-review", text: r + " to review" })); }
    if (n) { counts.appendChild(el("span", { class: "count count-info", text: plural(n, "note", "notes") })); }
    if (checks.length === 0) {
      counts.appendChild(el("span", { class: "count count-none", text: "All clear" }));
      list.appendChild(el("li", { class: "no-problems", text: "No problems found. The arithmetic, tax, dates and duplicate checks all passed." }));
      return;
    }
    checks.forEach(function (c) {
      var sev = SEVERITY[c.severity] || SEVERITY.INFO;
      var hasField = !!(c.fields && c.fields.length > 0);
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
        el("td", { class: "num", text: formatMoney(d.total) }),
        el("td", { text: formatDateTime(d.confirmedAt) }),
        el("td", { text: d.matchType || "–" })));
    });
    box.appendChild(el("div", { class: "duplicates-box" },
      el("h4", { text: "Possible duplicate of" }),
      el("div", { class: "table-scroll" },
        el("table", { class: "data-table" },
          el("thead", null, el("tr", null,
            el("th", { scope: "col", text: "Supplier" }),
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
      var optional = ["discount", "otherCharges", "roundingAdjustment"].indexOf(name) >= 0;
      if (optional && (f.value === null || f.value === undefined) && !hl[name]) { return; } // only shown when printed
      var inputId = fieldInputId(name);
      var badgeCell = el("td", null, confidenceBadge(f.confidence, f.edited));
      var input = el("input", {
        type: "text",
        id: inputId,
        value: f.value === null || f.value === undefined ? "" : String(f.value),
        placeholder: DATE_FIELDS.indexOf(name) >= 0 ? "yyyy-mm-dd" : name === "supplierCountry" ? "e.g. GB, IN, US" : "not found",
        autocomplete: "off",
        oninput: function (ev) { onFieldEdit({ kind: "field", name: name }, ev.target.value, badgeCell); }
      });
      var valueCell = el("td", null, input);
      if (name === "supplierCountry" && countryName(f.value)) {
        valueCell.appendChild(el("span", { class: "country-name", text: countryName(f.value) }));
      }
      tbody.appendChild(el("tr", { class: hl[name] ? "hl-" + hl[name] : null, "data-field": name },
        el("th", { scope: "row" }, el("label", { for: inputId, text: label }), rowFlag(hl[name])),
        valueCell,
        badgeCell,
        el("td", null, el("span", { class: "source", text: f.sourceText ? f.sourceText : "–" }))));
    });
  }

  function renderTaxLines() {
    var tbody = $("tax-body");
    clear(tbody);
    var lines = state.extraction.taxLines || [];
    $("tax-block").hidden = lines.length === 0;
    lines.forEach(function (t) {
      tbody.appendChild(el("tr", null,
        el("td", { text: t.label || "Tax" }),
        el("td", { class: "num", text: t.rate ? String(t.rate).replace(/%$/, "") + "%" : "–" }),
        el("td", { class: "num", text: formatMoney(t.taxableAmount) }),
        el("td", { class: "num", text: formatMoney(t.amount) })));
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
      tbody.appendChild(el("tr", null, el("td", { colspan: "8", class: "muted", text: "No line items were found." })));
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
          title: key === "description" && v ? String(v) : null,
          autocomplete: "off",
          oninput: function (ev) {
            if (key === "description") { ev.target.title = ev.target.value; }
            onFieldEdit({ kind: "line", index: i, key: key }, ev.target.value, badgeCell);
          }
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

  /** A small ledger worked out in the browser (display only; the server's checks are the authority). */
  function renderTotals() {
    var box = $("totals");
    clear(box);
    var e = state.extraction;
    var lines = e.lineItems || [];
    var cents = lines.map(function (li) { return toCents(li.lineTotal); });
    var linesSum = lines.length > 0 && cents.every(function (c) { return c !== null; })
      ? cents.reduce(function (a, b) { return a + b; }, 0) : null;
    var v = function (f) { return toCents(e[f] && e[f].value); };
    var sub = v("subtotal"), disc = v("discount"), charges = v("otherCharges"), tax = v("vatAmount"),
      round = v("roundingAdjustment"), total = v("total");
    var incl = e.pricesIncludeTax === true;
    var base = sub !== null ? sub : linesSum;
    var expected = base === null ? null
      : base - (disc || 0) + (charges || 0) + (incl ? 0 : (tax || 0)) + (round || 0);

    var rows = [["Line items add up to", linesSum, ""], ["Subtotal", sub, ""]];
    if (disc !== null) { rows.push(["− Discount", disc, ""]); }
    if (charges !== null) { rows.push(["+ Other charges", charges, ""]); }
    rows.push([incl ? "Tax (already in the prices)" : "+ Tax", tax, ""]);
    if (round !== null) { rows.push(["+ Rounding", round, ""]); }
    rows.push(["= Expected total", expected, "sum"]);
    rows.push(["Total on the invoice", total, "grand"]);

    var dl = el("dl", { class: "ledger" });
    rows.forEach(function (row) {
      dl.appendChild(el("dt", { class: row[2] || null, text: row[0] }));
      dl.appendChild(el("dd", { class: row[2] || null, text: centsToMoney(row[1]) }));
    });
    box.appendChild(dl);

    var linesTargets = [];
    if (linesSum !== null) {
      [0, disc || 0].forEach(function (d) { [0, charges || 0].forEach(function (c) { linesTargets.push(linesSum - d + c); }); });
    }
    var results = el("ul", { class: "totals-results" });
    results.appendChild(totalsMark("Line items match the subtotal", linesSum === null || sub === null ? null :
      linesTargets.some(function (t) { return Math.abs(t - sub) <= 2 || (incl && tax !== null && Math.abs(t - sub - tax) <= 2); }),
      linesSum !== null && sub !== null ? Math.abs(linesSum - sub) : 0));
    results.appendChild(totalsMark("The parts add up to the total", expected === null || total === null ? null :
      Math.abs(expected - total) <= 2, expected !== null && total !== null ? Math.abs(expected - total) : 0));
    box.appendChild(results);
  }

  function totalsMark(label, ok, diff) {
    if (ok === null) {
      return el("li", null, el("span", { class: "mark", "aria-hidden": "true", text: "–" }), label + ": can’t compare, a value is missing");
    }
    return el("li", { class: ok ? "ok" : "bad" },
      el("span", { class: "mark", "aria-hidden": "true", text: ok ? "✓" : "✖" }),
      label + (ok ? "" : " (off by " + centsToMoney(diff) + ")"));
  }

  function hasNonOverridable() {
    return ((state.result && state.result.checks) || []).some(function (c) {
      return c.severity === "BLOCK" && NON_OVERRIDABLE.indexOf(c.code) >= 0;
    });
  }

  // ---------------------------------------------------------------- AI explanation

  function loadExplanation() {
    var token = ++state.explainToken;
    var body = $("explain-body");
    clear(body);
    body.appendChild(el("div", { class: "skeleton", "aria-label": "Writing the explanation" },
      el("span"), el("span"), el("span"), el("span")));
    api.explain(state.extraction, state.fileName)
      .then(function (x) { if (token === state.explainToken) { renderExplanation(x); } })
      .catch(function (err) {
        if (token !== state.explainToken) { return; }
        clear(body);
        body.appendChild(el("p", { class: "explain-error", text: "The explanation isn't available right now (" + (err.error || NETWORK_ERROR)
          + "). The checks above still apply." }));
      });
  }

  function renderExplanation(x) {
    var body = $("explain-body");
    clear(body);
    if (x.summary) { body.appendChild(el("p", { class: "explain-summary", text: x.summary })); }
    if (x.points && x.points.length) {
      var list = el("ul", { class: "explain-points" });
      x.points.forEach(function (p, i) {
        var sev = (p.severity || "INFO").toLowerCase();
        var li = el("li", { class: "explain-point sev-" + sev, style: "animation-delay:" + (i * 0.06) + "s" },
          el("span", { class: "pdot", "aria-hidden": "true" }),
          el("div", null,
            el("h4", { text: p.title }),
            p.explanation ? el("p", { text: p.explanation }) : null,
            p.whatToCheck ? el("p", { class: "what" }, el("b", { text: "What to check: " }), p.whatToCheck) : null));
        list.appendChild(li);
      });
      body.appendChild(list);
    }
    if (x.checklist && x.checklist.length) {
      body.appendChild(el("p", { class: "checklist-title", text: "Before you decide" }));
      var cl = el("ul", { class: "checklist" });
      x.checklist.forEach(function (item, i) {
        cl.appendChild(el("li", null, el("label", null,
          el("input", { type: "checkbox", "aria-label": item, id: "check-item-" + i }), el("span", { text: item }))));
      });
      body.appendChild(cl);
    }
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
    var approve = $("confirm-btn");
    if (!state.result) {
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
    step("decision", decision === "DISAPPROVED" ? "fail" : "done", decision === "DISAPPROVED" ? "disapproved" : "approved");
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
    step("checks", "active", "re-checking");
    api.validate(state.extraction, state.fileName)
      .then(function (result) { renderResult(result); finishPipeline(result); })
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

  // ---------------------------------------------------------------- history + hero stats

  function loadHistory() {
    return api.history()
      .then(function (list) { renderHistory(list || []); renderStats(list || []); })
      .catch(function (err) {
        var box = $("history-content");
        clear(box);
        $("history-summary").textContent = "";
        box.appendChild(el("p", { class: "inline-error", text: "Could not load the history: " + (err.error || NETWORK_ERROR) }));
      });
  }

  function renderStats(list) {
    var disapproved = list.filter(function (inv) { return inv.decision === "DISAPPROVED"; }).length;
    var values = {
      total: list.length,
      approved: list.length - disapproved,
      disapproved: disapproved,
      flagged: list.filter(function (inv) { return inv.statusAtConfirm && inv.statusAtConfirm !== "READY"; }).length
    };
    Array.prototype.forEach.call(document.querySelectorAll("#hero-stats [data-stat]"), function (dd) {
      countUp(dd, values[dd.getAttribute("data-stat")] || 0);
    });
  }

  function countUp(node, target) {
    var from = parseInt(node.textContent, 10) || 0;
    if (prefersReducedMotion() || from === target) { node.textContent = String(target); return; }
    var start = null, duration = 900;
    function frame(t) {
      if (start === null) { start = t; }
      var p = Math.min(1, (t - start) / duration);
      var eased = 1 - Math.pow(1 - p, 3);
      node.textContent = String(Math.round(from + (target - from) * eased));
      if (p < 1) { requestAnimationFrame(frame); }
    }
    requestAnimationFrame(frame);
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
        el("td", { class: "num", text: formatMoney(inv.total, inv.currency || null) }),
        el("td", null, el("span", { class: "badge " + (isNo ? "badge-disapproved" : "badge-approved"), text: isNo ? "Disapproved" : "Approved" })),
        el("td", null, el("span", { class: "badge badge-" + status.toLowerCase(), text: status ? status.charAt(0) + status.slice(1).toLowerCase() : "–" })),
        el("td", { class: "reason-cell", text: (isNo ? inv.disapprovalReason : inv.overrideReason) || "–" })));
    });
    box.appendChild(el("div", { class: "table-scroll" },
      el("table", { class: "data-table", id: "history-table" },
        el("thead", null, el("tr", null,
          el("th", { scope: "col", text: "Decided" }),
          el("th", { scope: "col", text: "Supplier" }),
          el("th", { scope: "col", text: "Invoice no." }),
          el("th", { scope: "col", text: "Invoice date" }),
          el("th", { scope: "col", text: "Total" }),
          el("th", { scope: "col", text: "Decision" }),
          el("th", { scope: "col", text: "Tool’s status" }),
          el("th", { scope: "col", text: "Reason" }))),
        tbody)));
  }

  // ---------------------------------------------------------------- decoration

  /** Draws the guilloché rosette in the hero (decorative SVG, no data). */
  function drawGuilloche() {
    var g = $("guilloche");
    if (!g) { return; }
    var defs = svg("defs");
    var grad = svg("linearGradient", { id: "holo-line", x1: "0", y1: "0", x2: "1", y2: "1" });
    [["0", "#22D3EE"], [".35", "#A78BFA"], [".7", "#F472B6"], ["1", "#FBBF24"]].forEach(function (s) {
      grad.appendChild(svg("stop", { offset: s[0], "stop-color": s[1] }));
    });
    defs.appendChild(grad);
    g.appendChild(defs);
    var group = svg("g", { fill: "none", stroke: "url(#holo-line)", "stroke-width": "0.7" });
    for (var i = 0; i < 48; i++) {
      group.appendChild(svg("ellipse", { cx: "300", cy: "300", rx: "270", ry: "92", transform: "rotate(" + (i * 3.75) + " 300 300)", opacity: "0.55" }));
    }
    for (var j = 0; j < 36; j++) {
      group.appendChild(svg("ellipse", { cx: "300", cy: "300", rx: "150", ry: "44", transform: "rotate(" + (j * 5) + " 300 300)", opacity: "0.45" }));
    }
    g.appendChild(group);
  }

  // ---------------------------------------------------------------- wiring

  function init() {
    drawGuilloche();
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
