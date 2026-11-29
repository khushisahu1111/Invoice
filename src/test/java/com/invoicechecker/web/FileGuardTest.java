package com.invoicechecker.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.mock.web.MockMultipartFile;

import com.invoicechecker.web.FileGuard.GuardedFile;

class FileGuardTest {

	private final FileGuard guard = new FileGuard();

	static Arguments[] acceptedFiles() {
		return new Arguments[] {
				Arguments.of("invoice.pdf", ascii("%PDF-1.7\n%rest of file"), "application/pdf"),
				Arguments.of("scan.png", bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A), "image/png"),
				Arguments.of("photo.jpg", bytes(0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10), "image/jpeg"),
				Arguments.of("photo.webp", ascii("RIFF$\u0000\u0000\u0000WEBPVP8 "), "image/webp"),
		};
	}

	@ParameterizedTest
	@MethodSource("acceptedFiles")
	void acceptsSupportedMagicBytes(String name, byte[] content, String expectedMime) {
		GuardedFile result = guard.check(new MockMultipartFile("file", name, "application/octet-stream", content));

		assertThat(result.mimeType()).isEqualTo(expectedMime);
		assertThat(result.fileName()).isEqualTo(name);
		assertThat(result.bytes()).isEqualTo(content);
	}

	@Test
	void detectsTypeFromBytesNotFromNameOrContentType() {
		// A PDF named .png with an image content type is still a PDF.
		GuardedFile result = guard.check(new MockMultipartFile("file", "invoice.png", "image/png", ascii("%PDF-1.4")));

		assertThat(result.mimeType()).isEqualTo("application/pdf");
	}

	@Test
	void rejectsTextFile() {
		MockMultipartFile text = new MockMultipartFile("file", "notes.txt", "text/plain", ascii("Hello, this is text"));

		assertThatThrownBy(() -> guard.check(text))
				.isInstanceOf(BadRequestException.class)
				.hasMessage("Only PDF, PNG, JPEG or WEBP files are supported");
	}

	@Test
	void rejectsTextFilePretendingToBePdf() {
		MockMultipartFile fake = new MockMultipartFile("file", "invoice.pdf", "application/pdf", ascii("not a pdf"));

		assertThatThrownBy(() -> guard.check(fake))
				.isInstanceOf(BadRequestException.class)
				.hasMessage("Only PDF, PNG, JPEG or WEBP files are supported");
	}

	@Test
	void rejectsRiffThatIsNotWebp() {
		MockMultipartFile wav = new MockMultipartFile("file", "sound.wav", "audio/wav", ascii("RIFF$\u0000\u0000\u0000WAVEfmt "));

		assertThatThrownBy(() -> guard.check(wav)).isInstanceOf(BadRequestException.class);
	}

	@Test
	void rejectsEmptyFile() {
		MockMultipartFile empty = new MockMultipartFile("file", "empty.pdf", "application/pdf", new byte[0]);

		assertThatThrownBy(() -> guard.check(empty))
				.isInstanceOf(BadRequestException.class)
				.hasMessage("Please choose a file");
	}

	@Test
	void rejectsMissingFile() {
		assertThatThrownBy(() -> guard.check(null))
				.isInstanceOf(BadRequestException.class)
				.hasMessage("Please choose a file");
	}

	private static byte[] ascii(String s) {
		return s.getBytes(StandardCharsets.ISO_8859_1);
	}

	private static byte[] bytes(int... values) {
		byte[] b = new byte[values.length];
		for (int i = 0; i < values.length; i++) {
			b[i] = (byte) values[i];
		}
		return b;
	}
}
