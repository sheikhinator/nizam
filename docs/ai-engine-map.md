# Atlas AI engine map (Dec 15, branch atlas/engine)

How one message becomes an answer or an action, and what was fixed on Dec 15.

## 1. The path of a message

1. **DuetBrain.send** — on-device hooks first (Mind, Wonder, Living, Welcome, pins, icons). `ScreenMap.direct` opens a screen
   straight away only when a short message is exactly a screen's name ("api keys", "open notes").
2. **LocalCommands.parse** (`feature/agent/LocalCommands.kt`) — instant, offline shortcuts. Rules, in order:
   - questions are never logged ("how much water should I drink?")
   - any "no" is never acted on: don't, never, stop, cancel, undo, not now, mat karo, na karo
   - "remind me to… / add task… / todo…" is always a task, with its time read by `dueFrom`
   - plans are never logs: remind, need to, should, want to, will, later, tomorrow, tonight, in N minutes
   - "didn't / haven't / not yet / nahi" never logs water, sets or money; for a prayer it means *not prayed*
   - then water, prayer, gym set (never a sum: calculate, split, x price…), expense, theme (only with set/change/use…)
3. **Router.classify** (`net/Router.kt`) picks the lane:
   | Order | Rule | Lane |
   |---|---|---|
   | 1 | web toggle on, or a connected server named | ACT |
   | 2 | "how do I / how to / best way to…" not about his own mail, PC, tasks, money | CHAT |
   | 3 | STRONG: reminders, alarms, timers, logs ("i spent/drank/prayed…"), amounts, links, search, news, weather, cricket, rates, his mail/calendar/files, the PC, past days, briefs, bills, zakat, GitHub, keys | ACT |
   | 4 | REFINE: "make it shorter", "tell me about…" | CHAT |
   | 5 | IMPERATIVE: a command verb first, after "atlas", "please", "can you" | ACT |
   | 6 | GO_AHEAD: "yes", "do it", "haan", "kar do" (4 words or fewer) | ACT |
   | 7 | everything else | CHAT |
4. **CHAT lane** — `Converse.chat`: the core prompt voice (`assets/atlas/core_prompt.txt`), Groq GPT-OSS 120B and Gemini
   Flash-Lite race. The model can answer `ACT` to hand real work to the agent, so a missed action still gets done.
5. **ACT lane** — `AgentLoop.run`: JSON turns {reply, actions, assumptions, remember, continue}, up to 6 rounds.
   - Prompt: SYSTEM + `Actions.catalogueFor(message)` (38 everyday actions + 18 that fit the message in full, the rest by
     name, reachable with `find_tool`) + connected tools + **Atlas's voice** (`CorePrompt.voice`).
   - Models: Flash-Lite and Groq first, his chosen model after (`Router.endpoints`, Lane.ACT). Slow thinking models
     (3.8 Flash, Pro, Argon) never lead while he waits unless "think harder" is on (`Tiers.order`).
   - Broken JSON never reaches the chat (`salvage`).
6. **Actions.run** — `ArgFix.fix` maps what the model wrote onto what each action needs, then dispatch:
   `Actions` itself, `RepoActions.NAMES` (repo_*), `next12.FeatureActions.NAMES` (moments, twins, values…).
7. **Purpose.check** — asks first when an action's verb (call, send, delete, pay, post, book) wasn't in his words.
   Connected-tool calls (`mcp_call`, `api_call`, `send_to_pc`) are checked by their own read/write rules instead.

## 2. What was broken, and the fix

| What he saw | Cause | Fix |
|---|---|---|
| Robotic, stiff answers | about half of normal chat went to the agent lane, which had none of Atlas's voice | narrower router; the agent's reply now gets the core voice |
| Slow answers on anything needing a tool | the agent sent the full 17k-character action list every round, and his chosen model (3.8 Flash, ~41 s) went first | compact catalogue; fast models first; slow models demoted |
| "Does the opposite" | "remind me to drink water" logged water; "remind me to pray asr" marked Asr prayed; "I didn't drink water" logged water; "don't log that" logged; "I don't like the forest theme" set it; "calculate 500 x 12" logged a gym set | LocalCommands rules above |
| Wrong reminder times | "tomorrow at 11" was 9 AM with "at 11" left in the title; AI-made tasks with a due time in words had no reminder | `dueFrom` reads clock times, "in 20 min", weekdays, parts of day; `ArgFix` reads words and ISO dates |
| Every connected-tool call waited for approval | "mcp_call" contains "call" | `Purpose.check` matches whole name parts |
| Some features unreachable by the AI | read_screen, type_text, scroll, phone_nav, cinema_*, run_skill_from were handled but missing from the catalogue | added |
| Garbled JSON shown in chat | parse failure returned the raw text | `salvage` keeps the reply words |
| Tools found with find_tool couldn't be called | their arguments weren't shown | `AtlasMind` tool lines now carry `{params}` |

## 3. Tests

`project/app/src/test/java/com/nizam/app/IntentTest.kt` — 42 real messages with the lane they must take, two dozen shortcut
cases (including every "opposite" case above), 11 reminder times against a fixed clock, and the approval rule.
Report: `app/build/audit/intent.txt`. Runs in CI when a commit message has `[intent]` (it's also in `[audit]`).

## 4. Visual answers (Dec 15, second pass)

Atlas answers like an instrument: exact numbers, the working shown, and a visual whenever it's clearer than words.

- `feature/agent/Visuals.kt` picks the visual on the phone from his words and the last few chat lines:
  split (table + bar chart), breakdown (donut + table), calculation (key figures + working), comparison (table),
  trend (line chart), progress, plan (timeline or live plan screen), steps (numbered), how it works (flow diagram),
  figures, and "show me" after an answer (the visual of what was just said). Small talk gets none.
- The pick goes into both lanes as one exact instruction, with a short guide to the formats the chat draws
  (`RichText`: Markdown tables, ```chart, ```stats, ```timeline, ```progress, ```mermaid; `GenUi`: atlas-ui screens).
- The core prompt no longer forbids structure: numbers, plans, comparisons and processes are shown, not described.
- The agent may put a visual in a `visual` field; it's added under its words. If a reply says "here is the breakdown"
  with nothing under it, the agent gets one more round to deliver it.
- Numbers he's planning with ("I will get 150,000 a month, do the math") are never logged as if they happened.

Why it never showed visuals before: the chat lane's prompt said no lists or headings and dropped the format guide,
screens were allowed only when a few words matched, and the agent was told "one to three sentences".
Tests: `VisualTest.kt` (report `app/build/audit/visuals.txt`).

## 5. Doing what it's told, saying only what happened (build 681, Dec 15)

- **Play:** `feature/media/MediaPlay.kt`. "play X" (also "X chalao", "on spotify") is caught before the model. "Latest" is looked up on the web first, the video is found on YouTube's results page, and a ```player fence draws an in-chat player (`ui/components/PlayerCard.kt`, YouTube embed in a WebView, with YouTube Music and YouTube buttons). The agent's `play` action does the same; a `media` play key with a named song is turned into `play`. The play/pause/next keys (`mediaKey`) report done only when the music really changed.
- **Honest replies:** `feature/agent/Honest.kt` holds the model's reply against what the actions reported: all failed → says so; a claim (playing, sent, calling, alarm set, paused, DND, volume, brightness) with no successful action backing it → replaced with what happened; a quiet failure → added. Volume, brightness and Do Not Disturb read their setting back.
- **Web:** `feature/web/WebAnswer.kt`. News questions get real Google News headlines as ```news cards (`ui/components/WebCards.kt`). `Router.fresh()` sends current facts (products, prices, specs, scores, rates, people in office) to the agent with the web on; the agent reads the top pages first (`WebSearch.gather`, with Atlas's Gecko browser reading pages a plain download can't) and shows ```sources chips. Taps open pages in Atlas's own Firefox-engine browser (Gecko), or a reader where Gecko can't run. `Router.today()` tells every model today's date.
- **Screens a tool shows:** a `use_tool`/`open_screen`/`browser_open` step that says "shown in the chat" now really shows the screen.
- **Tables and charts:** a Markdown table inside a code fence renders as a table; tables with up to 4 columns fit the screen width; a chart mixing units (or far-apart scales) is drawn as one chart per metric (`ChartScale`).
- Tests: `HonestTest` (play, honest replies, news, sources) and `VisualTest` additions; both print in the `[intent]` CI step. Build 681 shipped as release build-681; its first test run was blocked by a Maven Central rate limit (429), so the tests ran on the next push.
