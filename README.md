<p align="center">
  <img src="src/main/webapp/images/Aether.ing.png" alt="aether.ing" width="96" />
</p>

<h1 align="center">aether.ing</h1>

<p align="center">
  An AI-native file editor and IDE that runs in the browser, backed by a self-hosted Java server.
</p>

<p align="center">
  <a href="https://aether.ing"><b>aether.ing</b></a> — official website ·
  <a href="https://aether.ing/hemera/">Hemera</a> — the companion model server ·
  <a href="https://aether.ing/privacy.html">Privacy</a> ·
  <a href="https://aether.ing/tos.html">Terms</a>
</p>

aether.ing is a triple-pane workspace — **Explorer**, **Editor**, and **AI Assistant** — for browsing, editing, and chatting with an LLM about files that live on your local disk, a remote server over SSH, Google Drive, or Dropbox. Beyond text and code it opens images, video and 3D models in their own viewers, and its agents can generate all three.

There is no build framework, no ORM, and no bundler. It's plain Java and JavaScript in **one war file of about 1.5 MB** that starts on Java alone (`java -jar aether.war`) and deploys unchanged into Jetty 12 or Tomcat 10.1/11.

## Features

- **Triple-pane workspace** — file explorer, CodeMirror-based code editor, and an AI chat pane, all in one page with no full reloads (a lightweight custom AJAX layer patches the DOM from server-rendered XML fragments).
- **Multiple storage backends** — a `FileProvider` abstraction unifies the local filesystem, SSH/SFTP servers, Google Drive, and Dropbox behind one interface, so the same explorer, editor, and AI tools work identically no matter where a file lives.
- **AI assistant with tool use** — agents (defined as JSON in `WEB-INF/agents/`) can read, write, patch, rename, move, copy, and search files, run commands, and ask the user for permission before any destructive action, streamed live over a WebSocket.
- **Web pages and MCP servers for the AI** — `webFetch` reads a public web page as text, and the tools of your own [MCP](https://modelcontextprotocol.io) servers (HTTP transport) are offered to agents as `mcp__<server>__<tool>`. Both ask before each call unless you mark a server as trusted, neither can reach the server's own network (an administrator may add a local MCP server), and what comes back is handed to the model as material, never as instruction.
- **Background agent runs** — every AI turn is a run owned by the user, not by the browser tab: it keeps working when the tab is closed, can be followed, steered, paused or answered from any device, survives a server restart, and can notify you by Web Push. Autonomous task agents only finish through stop gates (todos done, the project's verify command, a reviewer model).
- **Image studio** — a layered image viewer (move, scale, rotate, merge) with AI generation and editing. Ticked images and the open canvas are numbered Image 1..N, shown to the chat model and sent to the image model in that order; `@file` mentions in the prompt resolve to those numbers.
- **Video and 3D studios** — agents that plan with you, refine the source picture first, then order a video clip or a 3D mesh from a model server such as [Hemera](https://aether.ing/hemera/). A built-in player handles `mp4`/`m4v`/`webm`/`mov`; a three.js viewer opens `.glb` with PBR lighting, single-map views (base colour, normal, roughness, metallic, occlusion), vertex colours, a UV checker, a UV layout panel and wireframe.
- **Creative co-writer** — paragraph, variation, rephrase and suggestion commands for long-form writing. The cast is read from the project's `AGENTS.md` by a model and offered as a dropdown, so a passage can dwell on one character without changing the narration.
- **Bring your own model provider** — connect any number of OpenAI-compatible endpoints (Ollama, LM Studio, OpenRouter, Lemonade, hosted frontier APIs, ...) at once; every model from every provider shows up in a selector for its kind (text, image, video, 3D), labeled by provider. Settings for media models are generated from the parameter list the model server publishes.
- **Google Drive integration** — all your data (settings, chat sessions, and optionally the files themselves) can live in your own Google Drive.
- **Dropbox** — connect a Dropbox account as storage from the Storage Providers dialog (the administrator registers a Dropbox app once and enters its key and secret in Settings). Changes made elsewhere show up in the explorer through Dropbox's change feed.
- **Auto-save** — edits are debounced and buffered server-side in the session before being committed to the underlying file provider, so a dropped connection doesn't lose work.

## Tech stack

| Layer | Choice |
|---|---|
| Language | Java 25 |
| Server | Its own HTTP/1.1 + WebSocket server (`java -jar`), or any Jakarta Servlet 6 container: Jetty 12, Tomcat 10.1/11 |
| Server-side views | `*.jsp` pages compiled to plain Java classes at build time (no JSP engine at run time), rendered as XML fragments over a custom AJAX mechanism |
| Client | Vanilla JavaScript (`scriptlib.js`), CodeMirror for editing, three.js for the 3D viewer (both from a CDN) |
| Config/state | JSON files (own parser, `ing.aether.tools.JSON`), no database |
| SSH/SFTP | JSch 2.28.4 (mwiede fork), the only library, bundled in the war |
| Dropbox, MCP, web pages | Plain HTTP from the JDK, no SDKs |
| AI backend | Any OpenAI-compatible `/v1/chat/completions` endpoint (Ollama, etc.) over a WebSocket bridge |
| Media backend | OpenAI-style `/v1/images`, `/v1/videos` and a matching `/v1/3d/generations` job API |

No Spring, no Maven/Gradle, no ORM.

## Architecture

aether.ing follows a small variant of the Front Controller / Command pattern:

1. **`Dispatcher`** (`ing.aether.web`, servlet-free) is the front controller: it finds the command among the `@CommandRegister` bean classes, fills the bean and has `PageRenderer` write the page. The own server (`ing.aether.server`) calls it directly; inside a container **`Portal`** (a `WebFilter`) is only the thin adapter that hands the request over. An address that climbs (`../`, however it is encoded) is dropped before files or commands are looked at.
2. Each request is handled by a **`BeanObject`** subclass (e.g. `DocumentBean`, `BrowseBean`, `SettingBean`). Parameters are injected by `Dispatcher` through public setters — beans never call `request.getParameter()` directly.
3. The response is JSP content wrapped as `text/xml`, containing `<replacehtml>` and `<command>` tags. `AjaxText` handles CDATA-wrapping automatically and keeps file content and file names from being read as markup.
4. The client (`scriptlib.js`) fires requests with `makeRequest(...)`, patches the returned fragments into the page, and manages view state (`showView('browser' | 'editor' | 'image' | 'video' | 'model')`).
5. File I/O goes through **`FileProvider`** implementations (`LocalFileProvider`, `SshFileProvider`, `GoogleDriveProvider`, `DropboxProvider`), resolved per-session via **`PathMap`** and the provider registry.
6. The AI assistant (**`AgentWorker`**) streams chat and tool calls from an OpenAI-compatible endpoint over **`AetherWebSocket`** (`/socket/aetherui`), executing tool calls with a permission-request round trip to the client before anything destructive happens. Each turn runs inside an **`AgentRun`** managed by **`RunManager`**, with a detached session so it outlives the browser.
7. Media goes through **`ImageWorker`** (synchronous image generation and editing, layer documents) and **`MediaWorker`** (asynchronous video and 3D jobs: start, poll, download, cancel). Results are saved into the project through the file provider; raw bytes reach the viewers through the `image` and `media` commands, the latter with HTTP byte ranges for seeking.

### Data persistence, by tier

| Store | Contents | Lifetime |
|---|---|---|
| Sessions (own store, cookie `aether_session`) | Login identity (email, account id, admin flag) | The login survives a restart (sealed in `aether.sessions.vibed`); everything else in a session is memory only. A session without a login ends after 10 idle minutes |
| In-memory cache | Registered storage providers, cached settings | Cleared on context restart |
| `.vibed` files (encrypted, on disk) | Tokens only: Google OAuth tokens, the access tokens of the user's MCP servers, the refresh tokens of connected Dropbox accounts | Survives full server restarts |
| `aether.ing.setting.json` (in the user's Google Drive) | Storage provider list, MCP server list, generated SSH keypair | User-level, provider-agnostic |
| `.vibedlog` files (encrypted, on disk) | Append-only event log of each agent run, for replay on any device and resume after a restart | 30 days after the run's last event |
| `AGENTS.md` + `aether.ing.json` (in the working directory) | Project overview fed to the AI; chat sessions, AI config and the extracted character list | Per-project |
| `<image>.layers.json` (beside an image) | Layer document of a layered image | Per-image |

## Getting started

You need Java 25 to build (the result runs on Java 11 or newer; Java 21+ is used for virtual threads when present). There is no Maven or Gradle.

1. Build: `./build.sh` compiles the pages and the sources and writes `dist/aether.war`. The few compile-only jars (servlet and WebSocket API, JSch) are fetched from Maven Central on the first run, or taken from `buildlib/`. A built war is attached to each [release](https://github.com/peprasetya/aether.ing/releases).
2. Run it alone: `java -jar aether.war --port 8080` in the folder that should hold the data (`aether.json`, `*.vibed`). Keep `aether.json` private: it holds the keys the encrypted files are sealed with. The own server speaks plain http on `127.0.0.1` by default (`--host` changes that); put a proxy or tunnel in front for https.
3. Or deploy it in a container: copy the same war as `ROOT.war` into Jetty 12 or Tomcat 10.1/11. It must be the root of its host; under a sub-path it answers with an explanation.
4. On first run, `SetupBean` walks you through initial admin configuration.
5. Add at least one OpenAI-compatible LLM provider (e.g. a local Ollama install) from **Settings → LLM Providers** to enable the AI assistant.
6. Optional: image, video and 3D generation need a provider that serves those models. A provider that reports each model's kind in `/v1/models` gets its models sorted into the right selector; otherwise the kind is guessed from the model name.
7. Optional: for Dropbox storage, register an app at dropbox.com/developers with the redirect URI `https://<your host>/authdropbox` and the permissions `account_info.read`, `files.metadata.read`, `files.content.read` and `files.content.write`, then enter its key and secret under **Settings → Dropbox App**.

## License

MIT — see [LICENSE](LICENSE).
