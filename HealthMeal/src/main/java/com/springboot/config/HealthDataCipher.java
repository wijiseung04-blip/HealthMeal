package com.springboot.config;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * 건강검진 수치(민감정보) 컬럼 암호화. AES-256-GCM, 값마다 임의 IV.
 * 키는 환경변수 HEALTH_DATA_KEY(32바이트 Base64)로 받는다.
 * 올린 검진 파일(PDF·사진)도 같은 키로 파일째 암호화한다 (encryptFile).
 */
@Component
public class HealthDataCipher {

	private static final String PREFIX = "v1:";
	private static volatile HealthDataCipher current;

	private final SecretKeySpec key;
	private final SecureRandom random = new SecureRandom();

	public HealthDataCipher(@Value("${app.health-data-key}") String base64Key) {
		byte[] raw = Base64.getDecoder().decode(base64Key);
		if (raw.length != 32) throw new IllegalStateException("HEALTH_DATA_KEY는 32바이트(Base64)여야 합니다.");
		this.key = new SecretKeySpec(raw, "AES");
		current = this;
	}

	public String encrypt(String plain) {
		try {
			byte[] iv = new byte[12];
			random.nextBytes(iv);
			Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
			c.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
			byte[] enc = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
			return PREFIX + Base64.getEncoder().encodeToString(ByteBuffer.allocate(iv.length + enc.length).put(iv).put(enc).array());
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("암호화 실패", e);
		}
	}

	public String decrypt(String stored) {
		try {
			byte[] all = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
			Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
			c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, all, 0, 12));
			return new String(c.doFinal(all, 12, all.length - 12), StandardCharsets.UTF_8);
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("복호화 실패 (키가 바뀌었을 수 있음)", e);
		}
	}

	/** 암호화한 파일 앞 4바이트 표시. 이 표시가 없으면 암호화 전에 올린 파일이다 */
	private static final byte[] FILE_MAGIC = {'H', 'M', 'v', '1'};

	/**
	 * 파일 내용 암호화: [표시 4][IV 12][암호문 + 인증 태그 16].
	 * 저장 이름을 추가 인증 데이터(AAD)로 넣어, 암호문을 다른 파일 자리로 옮겨 붙이면 복호화가 실패한다
	 */
	public byte[] encryptFile(byte[] plain, String storedName) {
		try {
			byte[] iv = new byte[12];
			random.nextBytes(iv);
			Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
			c.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
			c.updateAAD(storedName.getBytes(StandardCharsets.UTF_8));
			byte[] enc = c.doFinal(plain);
			return ByteBuffer.allocate(FILE_MAGIC.length + iv.length + enc.length).put(FILE_MAGIC).put(iv).put(enc).array();
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("파일 암호화 실패", e);
		}
	}

	/** 파일 내용 복호화. 표시가 없는 파일(암호화 기능 전에 올린 파일)은 그대로 돌려준다 */
	public byte[] decryptFile(byte[] stored, String storedName) {
		if (!isEncryptedFile(stored)) return stored;
		try {
			int from = FILE_MAGIC.length;
			Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
			c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, stored, from, 12));
			c.updateAAD(storedName.getBytes(StandardCharsets.UTF_8));
			return c.doFinal(stored, from + 12, stored.length - from - 12);
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("파일 복호화 실패 (키가 바뀌었거나 파일이 바뀌었을 수 있음)", e);
		}
	}

	public static boolean isEncryptedFile(byte[] stored) {
		return stored.length > FILE_MAGIC.length + 12 && java.util.Arrays.equals(stored, 0, FILE_MAGIC.length, FILE_MAGIC, 0, FILE_MAGIC.length);
	}

	/** JPA 컬럼 변환기: Hibernate가 만들므로 스프링이 만든 암호기를 정적으로 참조한다 */
	@Converter
	public static class EncryptedDouble implements AttributeConverter<Double, String> {

		@Override
		public String convertToDatabaseColumn(Double value) {
			return value == null ? null : current.encrypt(Double.toString(value));
		}

		@Override
		public Double convertToEntityAttribute(String stored) {
			return stored == null ? null : Double.valueOf(current.decrypt(stored));
		}
	}
}
