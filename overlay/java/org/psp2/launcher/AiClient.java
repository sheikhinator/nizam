package org.psp2.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Sends a question (and optionally a screenshot of the game) to the user's own AI providers: the fastest
 * working one first, then the next one if it fails. Keys come from the encrypted on-phone store.
 */
public final class AiClient {
	public interface Callback { void done(String answer, String error); }

	private static final ExecutorService POOL = Executors.newFixedThreadPool(2);
	private static final Handler UI = new Handler(Looper.getMainLooper());
	private static List<String> order;      // Ranked providers, refreshed every 10 minutes.
	private static long orderAt;

	private AiClient() { }

	public static boolean hasKeys(Context ctx) {
		SecretStore s = new SecretStore(ctx);
		for (String p : AiRouter.ALL) if (s.has(p)) return true;
		return false;
	}

	/** Answers on the main thread. jpeg may be null for a text-only question. */
	public static void ask(Context ctx, String system, String prompt, byte[] jpeg, Callback cb) {
		final Context app = ctx.getApplicationContext();
		POOL.execute(() -> {
			String answer = null, error = "Add an AI key in PSP 2.0 > AI first";
			SecretStore secrets = new SecretStore(app);
			for (String p : providers(app, secrets)) {
				String key = secrets.get(p);
				if (key.isEmpty()) continue;
				try {
					answer = call(p, key, system, prompt, jpeg);
					if (answer != null && !answer.trim().isEmpty()) { error = null; break; }
					error = AiRouter.label(p) + " gave no answer";
				} catch (Exception e) {
					error = AiRouter.label(p) + ": " + e.getMessage();
					synchronized (AiClient.class) { orderAt = 0; }   // Re-rank next time.
				}
			}
			final String a = answer, e = error;
			UI.post(() -> cb.done(a, e));
		});
	}

	private static List<String> providers(Context app, SecretStore secrets) {
		synchronized (AiClient.class) {
			if (order == null || System.currentTimeMillis() - orderAt > 10 * 60 * 1000) {
				List<String> ranked = new ArrayList<>();
				for (AiRouter.Result r : new AiRouter(secrets).rank()) if (r.ok) ranked.add(r.provider);
				// Providers that didn't answer the check still get a try, last.
				for (String p : AiRouter.ALL) if (!ranked.contains(p) && secrets.has(p)) ranked.add(p);
				order = ranked;
				orderAt = System.currentTimeMillis();
				SharedPreferences prefs = app.getSharedPreferences("psp2", Context.MODE_PRIVATE);
				prefs.edit().putString("ai_order", android.text.TextUtils.join(",", ranked)).apply();
			}
			return new ArrayList<>(order);
		}
	}

	private static String call(String provider, String key, String system, String prompt, byte[] jpeg) throws Exception {
		String b64 = jpeg == null ? null : Base64.encodeToString(jpeg, Base64.NO_WRAP);
		if (provider.equals(AiRouter.GEMINI)) {
			JSONObject body = new JSONObject();
			JSONArray parts = new JSONArray();
			parts.put(new JSONObject().put("text", prompt));
			if (b64 != null) parts.put(new JSONObject().put("inline_data", new JSONObject().put("mime_type", "image/jpeg").put("data", b64)));
			body.put("contents", new JSONArray().put(new JSONObject().put("role", "user").put("parts", parts)));
			if (system != null) body.put("system_instruction", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", system))));
			JSONObject res = post("https://generativelanguage.googleapis.com/v1beta/models/gemini-flash-latest:generateContent",
					"x-goog-api-key", key, body);
			JSONArray out = res.getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts");
			StringBuilder sb = new StringBuilder();
			for (int i = 0; i < out.length(); i++) sb.append(out.getJSONObject(i).optString("text"));
			return sb.toString();
		}
		// Groq and OpenRouter speak the OpenAI chat format.
		String url, model;
		if (provider.equals(AiRouter.GROQ)) {
			url = "https://api.groq.com/openai/v1/chat/completions";
			model = b64 != null ? "meta-llama/llama-4-scout-17b-16e-instruct" : "llama-3.3-70b-versatile";
		} else {
			url = "https://openrouter.ai/api/v1/chat/completions";
			model = "openrouter/auto";
		}
		JSONArray messages = new JSONArray();
		if (system != null) messages.put(new JSONObject().put("role", "system").put("content", system));
		if (b64 == null) {
			messages.put(new JSONObject().put("role", "user").put("content", prompt));
		} else {
			JSONArray content = new JSONArray();
			content.put(new JSONObject().put("type", "text").put("text", prompt));
			content.put(new JSONObject().put("type", "image_url").put("image_url", new JSONObject().put("url", "data:image/jpeg;base64," + b64)));
			messages.put(new JSONObject().put("role", "user").put("content", content));
		}
		JSONObject body = new JSONObject().put("model", model).put("messages", messages).put("temperature", 0.3);
		JSONObject res = post(url, "Authorization", "Bearer " + key, body);
		return res.getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content");
	}

	private static JSONObject post(String url, String authHeader, String authValue, JSONObject body) throws Exception {
		HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
		try {
			c.setConnectTimeout(10000);
			c.setReadTimeout(45000);
			c.setDoOutput(true);
			c.setRequestMethod("POST");
			c.setRequestProperty("Content-Type", "application/json");
			c.setRequestProperty(authHeader, authValue);
			if (url.contains("openrouter.ai")) c.setRequestProperty("X-Title", "PSP 2.0");
			try (OutputStream os = c.getOutputStream()) {
				os.write(body.toString().getBytes(StandardCharsets.UTF_8));
			}
			int code = c.getResponseCode();
			String text = read(code < 400 ? c.getInputStream() : c.getErrorStream());
			if (code == 401 || code == 403) throw new Exception("key not accepted");
			if (code == 429) throw new Exception("limit reached for now");
			if (code >= 400) throw new Exception("error " + code);
			return new JSONObject(text);
		} finally {
			c.disconnect();
		}
	}

	private static String read(InputStream in) throws Exception {
		if (in == null) return "";
		try (InputStream is = in) {
			ByteArrayOutputStream bos = new ByteArrayOutputStream();
			byte[] buf = new byte[8192];
			int n;
			while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
			return new String(bos.toByteArray(), StandardCharsets.UTF_8);
		}
	}
}
