package org.psp2.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Keeps API keys encrypted with a key that never leaves the phone's Android Keystore. */
@android.annotation.TargetApi(23)
final class SecretStore {
	private static final String ALIAS = "psp2_api_keys";
	private static final String PREFS = "psp2_secrets";
	private final SharedPreferences prefs;

	SecretStore(Context ctx) {
		prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
	}

	static boolean supported() {
		return Build.VERSION.SDK_INT >= 23;
	}

	private static SecretKey key() throws Exception {
		KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
		ks.load(null);
		if (ks.containsAlias(ALIAS)) return ((KeyStore.SecretKeyEntry) ks.getEntry(ALIAS, null)).getSecretKey();
		KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
		kg.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
				.setBlockModes(KeyProperties.BLOCK_MODE_GCM)
				.setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
				.setKeySize(256)
				.build());
		return kg.generateKey();
	}

	void put(String name, String value) {
		if (value == null || value.trim().isEmpty()) {
			prefs.edit().remove(name).apply();
			return;
		}
		if (!supported()) return;
		try {
			Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
			c.init(Cipher.ENCRYPT_MODE, key());
			byte[] iv = c.getIV();
			byte[] enc = c.doFinal(value.trim().getBytes(StandardCharsets.UTF_8));
			prefs.edit().putString(name, Base64.encodeToString(iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(enc, Base64.NO_WRAP)).apply();
		} catch (Exception e) {
			prefs.edit().remove(name).apply();
		}
	}

	String get(String name) {
		String s = prefs.getString(name, null);
		if (s == null || !supported()) return "";
		try {
			String[] parts = s.split(":");
			Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
			c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
			return new String(c.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
		} catch (Exception e) {
			return "";
		}
	}

	boolean has(String name) {
		return prefs.contains(name);
	}
}
