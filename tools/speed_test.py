"""Measures time to first word for Atlas's reply models with the new core prompt. Keys come from env; never printed."""
import json, os, time, urllib.request, urllib.error

PROMPT = open('project/app/src/main/assets/atlas/core_prompt.txt').read()
fill = {"his_words": "yaar, bas, theek hai", "screens_that_fit": "budget (Budget); prayer (Prayer times)", "mood": "calm", "energy": "60",
        "humour": "50", "warmth": "60", "directness": "60", "chattiness": "30", "spotlight": "nothing much", "atlas_day": "quiet", "his_state": "relaxed"}
for k, v in fill.items(): PROMPT = PROMPT.replace("{{" + k + "}}", v)
ANCHOR = "\n\nReply as Atlas. First decide what kind of message this is, then answer at the right size: short, natural, no extras he didn't ask for."
CTX = "Their app right now: Monday 2:39 AM. Next prayer Fajr at 5:27 AM. Spent this week Rs 9,300.\n\nConversation so far:\nThem: help me prep the PRP portal docs\nAtlas: Done, the checklist is in your tasks.\n\nThem: "
MSGS = ["No, that's all", "kitna kharcha hua is hafte", "should I learn Python or SQL first for supply chain analytics"]

def stream(url, headers, body, parse):
    req = urllib.request.Request(url, data=json.dumps(body).encode(), headers={"Content-Type": "application/json", **headers})
    t0 = time.time(); first = None; out = []
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            for raw in r:
                line = raw.decode("utf8", "ignore").strip()
                if not line.startswith("data:"): continue
                d = line[5:].strip()
                if d == "[DONE]": break
                try: piece = parse(json.loads(d))
                except Exception: piece = ""
                if piece:
                    if first is None: first = time.time() - t0
                    out.append(piece)
    except urllib.error.HTTPError as e:
        return None, None, f"HTTP {e.code}: {e.read()[:160].decode('utf8','ignore')}"
    except Exception as e:
        return None, None, f"error: {e}"[:160]
    return first, time.time() - t0, "".join(out).strip().replace("\n", " / ")[:240]

def gemini(model, level):
    key = os.environ.get("GEMINI", "").split(",")[0].strip()
    if not key: return
    for m in MSGS:
        gc = {"maxOutputTokens": 800}
        if level: gc["thinkingConfig"] = {"thinkingLevel": level}
        body = {"systemInstruction": {"parts": [{"text": PROMPT}]}, "contents": [{"role": "user", "parts": [{"text": CTX + m + ANCHOR}]}], "generationConfig": gc}
        url = f"https://generativelanguage.googleapis.com/v1beta/models/{model}:streamGenerateContent?alt=sse&key={key}"
        f, t, txt = stream(url, {}, body, lambda j: "".join(p.get("text", "") for c in j.get("candidates", []) for p in c.get("content", {}).get("parts", []) if not p.get("thought")))
        report(f"gemini {model} think={level or 'default'}", m, f, t, txt)

def openai(name, url, key, model, extra):
    key = (key or "").split(",")[0].strip()
    if not key: return
    for m in MSGS:
        body = {"model": model, "stream": True, "max_tokens": 900, "messages": [{"role": "system", "content": PROMPT}, {"role": "user", "content": CTX + m + ANCHOR}], **extra}
        f, t, txt = stream(url, {"Authorization": "Bearer " + key}, body, lambda j: (j.get("choices") or [{}])[0].get("delta", {}).get("content") or "")
        report(f"{name} {model} {extra or ''}", m, f, t, txt)

def report(who, msg, first, total, txt):
    fs = f"{first:.2f}s" if first is not None else "-"
    ts = f"{total:.2f}s" if total is not None else "-"
    print(f"| {who} | {msg[:28]} | first word {fs} | done {ts} | {txt}")

for model, level in [("gemini-4-argon", "low"), ("gemini-3.8-flash", "minimal"), ("gemini-3.8-flash", "low"), ("gemini-3.6-flash", "minimal"), ("gemini-flash-latest", "minimal"), ("gemini-3.5-flash-lite", None)]:
    gemini(model, level)
for slot in ["FAST", "CUSTOM"]:
    u = os.environ.get(slot + "_URL", "")
    if "groq" in u:
        print(f"{slot} slot is Groq")
        openai("groq", "https://api.groq.com/openai/v1/chat/completions", os.environ.get(slot), "openai/gpt-oss-120b", {"reasoning_effort": "low"})
        openai("groq", "https://api.groq.com/openai/v1/chat/completions", os.environ.get(slot), "openai/gpt-oss-20b", {"reasoning_effort": "low"})
        break
    elif u: print(f"{slot} slot is not Groq (model {os.environ.get(slot + '_MODEL','?')})")
openai("openrouter", "https://openrouter.ai/api/v1/chat/completions", os.environ.get("OPENROUTER"), "openai/gpt-oss-120b:free", {"reasoning": {"effort": "low"}})
