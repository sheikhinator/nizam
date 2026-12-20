package org.psp2.launcher;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Picks the AI provider to use: it checks every provider that has a key at the same time and ranks the
 * working ones by speed, so the AI features always go to the fastest one that answers, and fall back to
 * the next one if it fails. The AI features themselves (translation, coach, save summaries) use this.
 */
final class AiRouter {
	static final String GROQ = "groq", GEMINI = "gemini", OPENROUTER = "openrouter";
	static final String[] ALL = { GROQ, GEMINI, OPENROUTER };

	static String label(String p) {
		switch (p) {
			case GROQ: return "Groq";
			case GEMINI: return "Gemini";
			default: return "OpenRouter";
		}
	}

	static final class Result {
		final String provider;
		final boolean ok;
		final long millis;
		final String detail;
		Result(String provider, boolean ok, long millis, String detail) {
			this.provider = provider; this.ok = ok; this.millis = millis; this.detail = detail;
		}
	}

	private final SecretStore secrets;
	AiRouter(SecretStore secrets) { this.secrets = secrets; }

	/** Checks all providers with keys in parallel; working ones first, fastest first. */
	List<Result> rank() {
		ExecutorService pool = Executors.newFixedThreadPool(3);
		List<Future<Result>> futures = new ArrayList<>();
		for (String p : ALL) {
			final String key = secrets.get(p);
			if (key.isEmpty()) continue;
			futures.add(pool.submit(() -> check(p, key)));
		}
		List<Result> out = new ArrayList<>();
		for (Future<Result> f : futures) {
			try { out.add(f.get(15, TimeUnit.SECONDS)); } catch (Exception e) { /* timed out: counts as not working */ }
		}
		pool.shutdownNow();
		Collections.sort(out, (a, b) -> a.ok != b.ok ? (a.ok ? -1 : 1) : Long.compare(a.millis, b.millis));
		return out;
	}

	private static Result check(String provider, String key) {
		long t0 = System.nanoTime();
		HttpURLConnection c = null;
		try {
			String url;
			switch (provider) {
				case GROQ: url = "https://api.groq.com/openai/v1/models"; break;
				case GEMINI: url = "https://generativelanguage.googleapis.com/v1beta/models"; break;
				default: url = "https://openrouter.ai/api/v1/key"; break;
			}
			c = (HttpURLConnection) new URL(url).openConnection();
			c.setConnectTimeout(8000);
			c.setReadTimeout(8000);
			if (provider.equals(GEMINI)) c.setRequestProperty("x-goog-api-key", key);
			else c.setRequestProperty("Authorization", "Bearer " + key);
			int code = c.getResponseCode();
			try (InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream()) {
				if (in != null) while (in.read(new byte[4096]) > 0) { /* drain */ }
			}
			long ms = (System.nanoTime() - t0) / 1_000_000;
			if (code == 200) return new Result(provider, true, ms, "Working, " + ms + " ms");
			if (code == 401 || code == 403) return new Result(provider, false, ms, "Key not accepted");
			if (code == 429) return new Result(provider, false, ms, "Limit reached for now");
			return new Result(provider, false, ms, "Error " + code);
		} catch (Exception e) {
			return new Result(provider, false, (System.nanoTime() - t0) / 1_000_000, "No connection");
		} finally {
			if (c != null) c.disconnect();
		}
	}
}
