package com.springboot.config;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 검진 파일 암호화: 되돌리기, 같은 내용도 매번 다른 암호문, 자리 바꾸기·키 변경 차단, 예전 평문 파일 호환 */
class HealthDataCipherTest {

	private static HealthDataCipher cipher(byte fill) {
		byte[] key = new byte[32];
		java.util.Arrays.fill(key, fill);
		return new HealthDataCipher(Base64.getEncoder().encodeToString(key));
	}

	private static final byte[] PDF = "%PDF-1.4\n검진 결과\n%%EOF".getBytes(StandardCharsets.UTF_8);

	@Test
	void 파일을_암호화하면_원본이_보이지_않고_복호화하면_같다() {
		HealthDataCipher c = cipher((byte) 1);
		byte[] enc = c.encryptFile(PDF, "a.pdf");
		assertThat(HealthDataCipher.isEncryptedFile(enc)).isTrue();
		assertThat(new String(enc, StandardCharsets.ISO_8859_1)).doesNotContain("%PDF");
		assertThat(c.decryptFile(enc, "a.pdf")).isEqualTo(PDF);
		assertThat(c.encryptFile(PDF, "a.pdf")).isNotEqualTo(enc); // 파일마다 새 IV
	}

	@Test
	void 다른_파일_자리로_옮기거나_키가_다르면_복호화하지_않는다() {
		byte[] enc = cipher((byte) 1).encryptFile(PDF, "a.pdf");
		assertThatThrownBy(() -> cipher((byte) 1).decryptFile(enc, "b.pdf")).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> cipher((byte) 2).decryptFile(enc, "a.pdf")).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void 암호화_전에_올린_평문_파일은_그대로_읽는다() {
		assertThat(cipher((byte) 1).decryptFile(PDF, "old.pdf")).isEqualTo(PDF);
	}
}
