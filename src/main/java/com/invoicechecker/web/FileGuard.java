package com.invoicechecker.web;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

/** Checks an upload and detects its type from magic bytes (never the browser's content type). */
@Component
public class FileGuard {

	public record GuardedFile(String fileName, String mimeType, byte[] bytes) {
	}

	public GuardedFile check(MultipartFile file) {
		if (file == null || file.isEmpty()) {
			throw new BadRequestException("Please choose a file");
		}
		byte[] bytes;
		try {
			bytes = file.getBytes();
		}
		catch (IOException e) {
			throw new BadRequestException("The file could not be read");
		}
		if (bytes.length == 0) {
			throw new BadRequestException("Please choose a file");
		}
		String mimeType = detectMimeType(bytes);
		if (mimeType == null) {
			throw new BadRequestException("Only PDF, PNG, JPEG or WEBP files are supported");
		}
		String fileName = file.getOriginalFilename();
		if (fileName == null || fileName.isBlank()) {
			fileName = "upload";
		}
		return new GuardedFile(fileName, mimeType, bytes);
	}

	static String detectMimeType(byte[] b) {
		if (startsWith(b, 0, "%PDF-".getBytes(StandardCharsets.US_ASCII))) {
			return "application/pdf";
		}
		if (startsWith(b, 0, new byte[] { (byte) 0x89, 0x50, 0x4E, 0x47 })) {
			return "image/png";
		}
		if (startsWith(b, 0, new byte[] { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF })) {
			return "image/jpeg";
		}
		if (startsWith(b, 0, "RIFF".getBytes(StandardCharsets.US_ASCII))
				&& startsWith(b, 8, "WEBP".getBytes(StandardCharsets.US_ASCII))) {
			return "image/webp";
		}
		return null;
	}

	private static boolean startsWith(byte[] data, int offset, byte[] prefix) {
		if (data.length < offset + prefix.length) {
			return false;
		}
		for (int i = 0; i < prefix.length; i++) {
			if (data[offset + i] != prefix[i]) {
				return false;
			}
		}
		return true;
	}
}
