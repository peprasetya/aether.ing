<%@page pageEncoding="UTF-8" %><jsp:useBean id="bean" scope="request" class="ing.aether.beans.BeanObject" /><html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1, minimum-scale=1, maximum-scale=1, user-scalable=no">
<meta name="application-name" content="Aether">
<meta name="theme-color" content="#2563eb">
<link rel="manifest" href="/resources/manifest.json">
<link rel="apple-touch-icon" href="/images/Aether.ing.png">
<link rel="icon" href="/images/Aether.ing.png">
<title>aether.ing</title>
<%
  // The files' times in the address: a browser fetches them again only after they changed
  long cssTime = ing.aether.Aether.resources().lastModified("/maintemplate.css");
  long libTime = ing.aether.Aether.resources().lastModified("/resources/lib/editor.js");
  long jsTime = ing.aether.Aether.resources().lastModified("/scriptlib.js");
%>
<link rel="stylesheet" href="/maintemplate.css?<%=cssTime%>">
<%-- CodeMirror and marked come with the war (buildtools/libraries.txt); the terminal, more languages and three.js are
     fetched from there when they are first needed --%>
<link rel="stylesheet" href="/resources/lib/editor.css?<%=libTime%>">
<script type="importmap">{"imports":{"three":"/resources/lib/three/three.js","three/addons/":"/resources/lib/three/"}}</script>
<script src="/scriptlib.js?<%=jsTime%>"></script>
<script src="/resources/lib/editor.js?<%=libTime%>"></script>
<script>window.aetherLibraries = "<%=libTime%>";</script>
</head>
<body ontouchstart="" class="<%=bean.getAccount()==null?"logged-out":"logged-in"%>">

<header id="header">
  <div class="brand">
    <svg viewBox="0 0 120 120" class="logo">
      <g stroke="currentColor" stroke-width="6" stroke-linecap="round">
        <line x1="20" y1="20" x2="60" y2="40"></line>
        <line x1="60" y1="40" x2="40" y2="80"></line>
        <line x1="40" y1="80" x2="80" y2="80"></line>
        <line x1="80" y1="80" x2="100" y2="40"></line>
        <line x1="100" y1="40" x2="60" y2="20"></line>
      </g>
      <g fill="currentColor">
        <circle cx="20" cy="20" r="6"></circle>
        <circle cx="60" cy="20" r="6"></circle>
        <circle cx="100" cy="40" r="6"></circle>
        <circle cx="80" cy="80" r="6"></circle>
        <circle cx="40" cy="80" r="6"></circle>
        <circle cx="60" cy="50" r="9"></circle>
      </g>
    </svg> aether.ing
  </div>
  <div class="menu-items">
    <div id="hw-monitor" class="hw-monitor"></div>
    <span id="run-attention-badge" class="attention-badge hidden" onclick="toggleRunsPanel(event)" title="Agent runs waiting for you"></span>
    <div class="menu-btn" onclick="toggleProfileMenu(event)" role="button" tabindex="0" aria-label="Settings and account">
      <div class="ws-status" id="ws-status">
        <svg viewBox="0 0 24 24" fill="currentColor"><path d="M12 12c2.7 0 5-2.3 5-5s-2.3-5-5-5-5 2.3-5 5 2.3 5 5 5zm0 2c-3.3 0-10 1.7-10 5v3h20v-3c0-3.3-6.7-5-10-5z"/></svg>
      </div>
      <div id="profile-menu-container">
      <div id="profile-dropdown" class="profile-dropdown">
        <% if (bean.isAdmin()) { %>
        <div class="dropdown-item" role="button" tabindex="0" onclick="showSettings()">Settings</div>
        <% 
          Object[] auths = ing.aether.Aether.getProperties("Authentication");
          if (auths == null || auths.length == 0) { 
        %>
        <div class="dropdown-item" role="button" tabindex="0" onclick="if(typeof showView === 'function')showView('browser');makeRequest('setup','')">System Setup</div>
        <% } %>
        <% } %>
        <div class="dropdown-item" role="button" tabindex="0" onclick="enablePushNotifications()">Enable Notifications</div>
        <div class="dropdown-item logout" role="button" tabindex="0" onclick="logout()">Logout</div>
      </div>
      </div>
    </div>
  </div>
</header>

<div class="workspace" id="workspace">
  <div class="pane" id="pane-files" role="navigation" aria-label="Explorer">
    <div class="pane-header">
      <span>Explorer</span>
      <div class="explorer-actions">
        <button class="explorer-action-btn" onclick="createNewFile()" title="New File" id="new-file-btn" disabled>
          <svg viewBox="0 0 24 24"><path d="M14 2H6c-1.1 0-1.99.9-1.99 2L4 20c0 1.1.89 2 1.99 2H18c1.1 0 2-.9 2-2V8l-6-6zM6 20V4h7v5h5v11H6z"/></svg>
        </button>
        <button class="explorer-action-btn" onclick="createNewFolder()" title="New Folder" id="new-folder-btn" disabled>
          <svg viewBox="0 0 24 24"><path d="M20 6h-8l-2-2H4c-1.1 0-1.99.9-1.99 2L4 18c0 1.1.9 2 2 2h14c1.1 0 2-.9 2-2V8c0-1.1-.9-2-2-2zm0 12H6V6h3.17l2 2H20v10z"/></svg>
        </button>
        <button class="explorer-action-btn" onclick="chooseUpload()" title="Upload files (or drop them here)" id="upload-btn">
          <svg viewBox="0 0 24 24"><path d="M9 16h6v-6h4l-7-7-7 7h4v6zm-4 2h14v2H5v-2z"/></svg>
        </button>
        <input type="file" id="upload-files" class="hidden" multiple aria-label="Files to upload">
        <button class="explorer-action-btn" onclick="showDialog('provider','')" title="Add Storage Provider" id="add-provider-btn">
          <svg viewBox="0 0 24 24"><path d="M20 13H4c-.55 0-1 .45-1 1v6c0 .55.45 1 1 1h16c.55 0 1-.45 1-1v-6c0-.55-.45-1-1-1zM7 19c-1.1 0-2-.9-2-2s.9-2 2-2 2 .9 2 2-.9 2-2 2zM20 3H4c-.55 0-1 .45-1 1v6c0 .55.45 1 1 1h16c.55 0 1-.45 1-1V4c0-.55-.45-1-1-1zM7 9c-1.1 0-2-.9-2-2s.9-2 2-2 2 .9 2 2-.9 2-2 2z"/></svg>
        </button>
        <button class="explorer-action-btn" onclick="showDialog('mcp','')" title="MCP Servers (more tools for the AI)" id="mcp-servers-btn">
          <svg viewBox="0 0 24 24"><path d="M16 7V3h-2v4h-4V3H8v4H6v6.5c0 1.9 1.3 3.6 3.2 4.2l.3.1V21h5v-3.2l.3-.1c1.9-.6 3.2-2.300 3.2-4.200V7h-2z"/></svg>
        </button>
        <button class="explorer-action-btn" onclick="makeRequest('menu','')" title="Refresh Explorer">
          <svg viewBox="0 0 24 24"><path d="M17.65 6.35C16.2 4.9 14.21 4 12 4c-4.42 0-7.99 3.58-7.99 8s3.57 8 7.99 8c3.73 0 6.84-2.55 7.73-6h-2.08c-.82 2.33-3.04 4-5.65 4-3.31 0-6-2.69-6-6s2.69-6 6-6c1.66 0 3.14.69 4.22 1.78L13 11h7V4l-2.35 2.35z"/></svg>
        </button>
        <button class="explorer-action-btn hidden" onclick="pasteMovedItem()" title="Paste here" id="paste-btn">
          <svg viewBox="0 0 24 24"><path d="M19 3h-4.18C14.4 1.84 13.3 1 12 1c-1.3 0-2.4.84-2.82 2H5c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h14c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2zm-7 0c.55 0 1 .45 1 1s-.45 1-1 1-1-.45-1-1 .45-1 1-1zm7 16H5V5h2v3h10V5h2v14z"/></svg>
        </button>
      </div>
    </div>
    <div class="search-container">
      <input type="search" id="file-search" placeholder="Search files..." aria-label="Search files" class="search-input" title="Enter searches. Ctrl+P opens a file by a few letters of its name" onkeydown="if(event.key==='Enter')searchFiles(this.value);else if(event.key==='Escape')closeSearch()" oninput="if(!this.value)closeSearch()">
      <label class="find-option search-option" title="Search what is written in the files, not their names"><input type="checkbox" id="search-in-text" onchange="var q=document.getElementById('file-search').value;if(q)searchFiles(q)"> in text</label>
    </div>
    <div id="move-chip" class="selection-preview hidden">
      <div class="selection-header">
        <span id="move-chip-text">Moving…</span>
        <span class="selection-clear" role="button" tabindex="0" onclick="cancelMoveItem()" title="Cancel move">✕</span>
      </div>
    </div>
    <%-- While the server works on a file operation: on Google Drive every file is its own call --%>
    <div id="tree-busy" class="tree-busy hidden" role="status">
      <span class="tree-busy-spinner"></span>
      <span id="tree-busy-text" class="tree-busy-text"></span>
    </div>
    <%-- Ticked files go to the AI; this bar also moves or deletes them together --%>
    <div id="tick-bar" class="tick-bar hidden">
      <span id="tick-count" class="tick-count"></span>
      <button type="button" class="p-btn" onclick="moveTickedFiles()" title="Then tap Paste in the header (working directory) or Paste here in a folder's ⋮ menu">Move</button>
      <button type="button" class="p-btn" onclick="downloadTicked()">Download</button>
      <button type="button" class="p-btn" onclick="deleteTickedFiles()">Delete</button>
      <button type="button" class="p-btn" onclick="untickAll()" title="Untick all">✕</button>
    </div>
    <div id="search-results" class="search-results hidden"></div>
    <div id="menu" class="file-list" role="tree" aria-label="Files" tabindex="0"></div>
    <div class="splitter" data-pane="files" role="separator" aria-orientation="vertical" aria-label="Width of the explorer" aria-valuemin="170" aria-valuemax="560" aria-valuenow="250" tabindex="0"></div>
  </div>

  <div class="pane" id="pane-editor" role="main">
    <div class="pane-header">
      <div class="filename-container">
        <span id="current-filename">No file open</span>
        <span id="save-status"></span>
      </div>
      <button class="explorer-action-btn" onclick="toggleTerminal()" title="Terminal (SSH projects)" id="terminal-toggle-btn">
        <svg viewBox="0 0 24 24"><path d="M20 4H4c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V6c0-1.1-.9-2-2-2zm0 14H4V8h16v10zm-13.5-1l4-4-4-4L5 10.5 7.5 13 5 15.5 6.5 17zM12 17h6v-2h-6v2z"/></svg>
      </button>
      <button class="p-btn md-tool-btn hidden" id="md-add-btn" onclick="showDocMedia()" title="Add an image, video or sound at the cursor">+ Media</button>
      <button class="p-btn md-tool-btn hidden" id="md-toggle-btn" onclick="toggleMarkdownView()" title="Switch between the text and how it reads">View</button>
      <button class="explorer-action-btn hidden" id="find-btn" onclick="openFindBar('find')" title="Find (Ctrl+F), replace (Ctrl+H), go to line (Ctrl+G)">
        <svg viewBox="0 0 24 24"><path d="M15.5 14h-.79l-.28-.27A6.471 6.471 0 0 0 16 9.500 6.500 6.500 0 1 0 9.500 16c1.610 0 3.090-.59 4.230-1.570l.27.28v.79l5 4.990L20.490 19l-4.990-5zm-6 0C7.010 14 5 11.990 5 9.500S7.010 5 9.500 5 14 7.010 14 9.500 11.990 14 9.500 14z"/></svg>
      </button>
      <div class="edit-label" id="edit-label"></div>
    </div>
    <div id="doc-bar" class="doc-bar hidden" role="status"></div>
    <div id="find-bar" class="find-bar hidden" role="search">
      <div class="find-row">
        <input type="text" id="find-text" class="find-input" placeholder="Find, or :120 for a line" aria-label="Find in this file" autocomplete="off" autocapitalize="off" spellcheck="false">
        <span id="find-count" class="find-count" role="status"></span>
        <button type="button" class="p-btn" onclick="findStep(-1)" title="Previous match (Shift+Enter)">↑</button>
        <button type="button" class="p-btn" onclick="findStep(1)" title="Next match (Enter)">↓</button>
        <label class="find-option" title="Capitals matter"><input type="checkbox" id="find-case"> Aa</label>
        <label class="find-option" title="The search is a regular expression"><input type="checkbox" id="find-regex"> .*</label>
        <button type="button" class="p-btn" onclick="document.getElementById('find-replace-row').classList.toggle('hidden')" title="Replace (Ctrl+H)">Replace…</button>
        <button type="button" class="p-btn" onclick="closeFindBar()" title="Close (Esc)">✕</button>
      </div>
      <div class="find-row hidden" id="find-replace-row">
        <input type="text" id="replace-text" class="find-input" placeholder="Replace with" aria-label="Replace with" autocomplete="off" autocapitalize="off" spellcheck="false">
        <button type="button" class="p-btn" onclick="replaceMatch(false)">Replace</button>
        <button type="button" class="p-btn" onclick="replaceMatch(true)">Replace all</button>
      </div>
    </div>
    <div id="panel"></div>
    <div id="editor-container" class="hidden"></div>
    <div id="markdown-container" class="hidden"><div id="markdown-view" class="md-view"></div></div>
    <div id="image-container" class="hidden">
      <div class="image-toolbar">
        <button class="p-btn" onclick="imageZoom(0)" title="Fit to pane">Fit</button>
        <button class="p-btn" onclick="imageZoom(-1)" title="Zoom out">−</button>
        <button class="p-btn" onclick="imageZoom(1)" title="Zoom in">+</button>
        <button class="p-btn image-mode-btn" id="image-mode-btn" onclick="setImageMode(imgMode === 'view' ? 'edit' : 'view')">✋ View</button>
        <button class="p-btn" onclick="document.getElementById('layer-upload').click()" title="Add an image from this device as a new layer">+ Layer</button>
        <input type="file" id="layer-upload" accept="image/*" class="hidden" onchange="uploadLayerFile(this)">
        <button class="p-btn" onclick="mergeLayers()" title="Save all visible layers as one new PNG">Merge ⇩</button>
        <span id="image-info" class="image-info"></span>
      </div>
      <div class="image-body">
        <div id="image-stage" class="image-stage"><canvas id="image-canvas"></canvas></div>
        <div id="layer-panel" class="layer-panel"></div>
      </div>
    </div>
    <div id="video-container" class="hidden">
      <div class="image-toolbar">
        <button class="p-btn" onclick="saveVideoFrame()" title="Save the frame on screen as a PNG beside the video: edit it, or use it as the first frame of the next clip">Save frame ⇩</button>
        <label class="media-check"><input type="checkbox" onchange="toggleVideoLoop(this.checked)"> Loop</label>
        <span id="video-info" class="image-info"></span>
      </div>
      <div class="media-stage"><video id="video-player" controls playsinline preload="metadata"></video></div>
    </div>
    <div id="audio-container" class="hidden">
      <div class="image-toolbar">
        <label class="media-check"><input type="checkbox" onchange="toggleAudioLoop(this.checked)"> Loop</label>
        <select id="audio-rate" class="model-view-mode" onchange="setAudioRate(this.value)" title="Playback speed">
          <option value="0.75">0.75×</option>
          <option value="1" selected>1×</option>
          <option value="1.25">1.25×</option>
          <option value="1.5">1.5×</option>
          <option value="2">2×</option>
        </select>
        <button class="p-btn" onclick="cloneVoiceFromPlayer()" title="Clone a voice from this recording: 5–20 seconds of one person speaking naturally">🎙 Clone voice…</button>
        <span id="audio-info" class="image-info"></span>
      </div>
      <div class="media-stage audio-stage">
        <div id="audio-title" class="audio-title"></div>
        <canvas id="audio-wave" class="audio-wave" title="Tap to jump there"></canvas>
        <audio id="audio-player" controls preload="metadata"></audio>
      </div>
    </div>
    <div id="model-container" class="hidden">
      <div class="image-toolbar">
        <select id="model-view-mode" class="model-view-mode" onchange="setModelViewMode(this.value)" title="What the surface shows">
          <option value="pbr">PBR (lit)</option>
          <option value="base">Base colour</option>
          <option value="vertex">Vertex colour</option>
          <option value="normalmap">Normal map</option>
          <option value="roughness">Roughness</option>
          <option value="metallic">Metallic</option>
          <option value="ao">Occlusion</option>
          <option value="uvchecker">UV checker</option>
          <option value="clay">Shape only (clay)</option>
          <option value="normals">Surface normals</option>
        </select>
        <label class="media-check"><input type="checkbox" id="model-wireframe" onchange="toggleModelWireframe()"> Wireframe</label>
        <label class="media-check"><input type="checkbox" id="model-uv-toggle" onchange="toggleModelUv(this.checked)"> UV layout</label>
        <button class="p-btn" onclick="resetModelCamera()" title="Frame the whole model">Fit</button>
        <button class="p-btn" onclick="saveModelSnapshot()" title="Save this view as a PNG beside the model">Snapshot ⇩</button>
        <span id="model-info" class="image-info"></span>
      </div>
      <div class="image-body">
        <div id="model-stage" class="model-stage"></div>
        <div id="model-uv" class="model-uv hidden"><canvas id="model-uv-canvas"></canvas><div id="model-uv-note" class="model-uv-note"></div></div>
      </div>
    </div>
    <textarea id="file-content-buffer" style="display:none"></textarea>
  </div>

  <div class="pane" id="pane-chat" role="complementary" aria-label="AI Assistant">
    <div class="splitter" data-pane="chat" role="separator" aria-orientation="vertical" aria-label="Width of the AI pane" aria-valuemin="260" aria-valuemax="900" aria-valuenow="350" tabindex="0"></div>
    <div class="pane-header">
      <span>AI Assistant</span>
      <div class="header-selectors" id="header-selectors">
        <!-- Only this wrapper is regenerated by menu.jsp; the chat-history menu below must survive that refresh -->
        <div id="agent-select-container">
          <select id="agent-select" class="agent-select" aria-label="Agent" onchange="onAgentChange()"></select>
        </div>
        <div id="runs-menu-container">
          <button class="explorer-action-btn" onclick="toggleRunsPanel(event)" title="Agent runs (all devices)">
            <svg viewBox="0 0 24 24"><path d="M13 2.05v2.02c3.95.49 7 3.85 7 7.93 0 3.21-1.92 6-4.72 7.28L13 17v5h5l-1.22-1.22C19.91 19.07 22 15.76 22 12c0-5.18-3.95-9.45-9-9.95zM11 2.05C5.95 2.55 2 6.82 2 12c0 3.76 2.09 7.07 5.22 8.78L6 22h5V2.05zM11 17l-3-3 1.41-1.41L11 14.17V17z"/></svg>
            <span id="runs-badge" class="runs-badge hidden"></span>
          </button>
          <div id="runs-dropdown" class="session-dropdown runs-dropdown" onclick="event.stopPropagation()">
            <div class="runs-dropdown-title">Agent runs <button type="button" class="p-btn" onclick="document.getElementById('runs-dropdown').classList.remove('show');showDialog('schedule','')" title="Runs that start by themselves">⏰ Schedules</button></div>
            <div id="runs-list"></div>
          </div>
        </div>
        <div id="session-menu-container">
          <button class="explorer-action-btn" onclick="toggleSessionMenu(event)" title="Chat History">
            <svg viewBox="0 0 24 24"><path d="M13 3a9 9 0 0 0-9 9H1l3.89 3.89.07.14L9 12H6a7 7 0 1 1 7 7c-1.9 0-3.6-.79-4.83-2.06l-1.42 1.42A8.95 8.95 0 0 0 13 21a9 9 0 0 0 0-18zm-1 5v5l4.28 2.54.72-1.21-3.5-2.08V8H12z"/></svg>
          </button>
          <div id="session-dropdown" class="session-dropdown">
            <div id="session-list"></div>
            <div class="session-dropdown-footer">
              <button class="p-btn" onclick="clearAllSessions()">Clear All</button>
            </div>
          </div>
        </div>
        <button class="explorer-action-btn" onclick="clearChat()" title="Clear Chat & New Session">
          <svg viewBox="0 0 24 24"><path d="M6 19c0 1.1.9 2 2 2h8c1.1 0 2-.9 2-2V7H6v12zM19 4h-3.5l-1-1h-5l-1 1H5v2h14V4z"/></svg>
        </button>
      </div>
    </div>
    <div class="chat-container">
      <div id="run-banner" class="run-banner hidden"></div>
      <div id="todo-card" class="todo-card hidden">
        <div class="todo-header" role="button" tabindex="0" onclick="toggleTodoCard()">
          <span id="todo-title">📋 Tasks</span>
          <span id="todo-progress"></span>
        </div>
        <div class="todo-items" id="todo-items"></div>
      </div>
      <div class="chat-history" id="chat-history">
        <div class="msg ai chat-start">Ask about the open file or the whole project, or give the AI something to do.</div>
      </div>
      <div class="chat-down-row"><button type="button" id="chat-down" class="chat-down hidden" onclick="chatToEnd()" title="To the end of the chat">↓</button></div>
      <div class="chat-controls">
        <%-- Models and generation settings fold into one summary line, so the chat keeps its room on a phone --%>
        <div id="ai-options" class="ai-options">
        <button type="button" id="ai-options-toggle" class="ai-options-toggle" onclick="toggleAiOptions()" title="Models and settings">
          <span class="ai-options-icon">⚙</span><span id="ai-options-summary" class="ai-options-summary">Options</span><span class="ai-options-caret">▾</span>
        </button>
        <div id="ai-options-body" class="ai-options-body">
        <div class="chat-selectors" id="ai-selectors">
          <select id="model-select" class="model-select" aria-label="Model" onchange="renderThinkingOptions()">
            <!-- Models will be populated here -->
          </select>
          <select id="image-model-select" class="model-select hidden" title="Image model"></select>
          <select id="thinking-mode" class="thinking-select" aria-label="Thinking">
             <option value="off">🧠 Thinking: off</option>
             <option value="low">🧠 Thinking: low</option>
             <option value="medium">🧠 Thinking: medium</option>
             <option value="high">🧠 Thinking: high</option>
          </select>
        </div>
        <!-- Outside #ai-selectors on purpose: menu.jsp regenerates that block and would reset these choices -->
        <div id="image-ai-controls" class="image-ai-controls hidden">
          <select id="image-size" title="Output size (multiples of 32)">
            <option value="auto">Size: match canvas</option>
            <option value="512x512">512×512</option>
            <option value="768x768">768×768</option>
            <option value="1024x1024">1024×1024</option>
            <option value="768x512">768×512</option>
            <option value="512x768">512×768</option>
            <option value="1024x768">1024×768</option>
            <option value="768x1024">768×1024</option>
          </select>
          <label title="Fewer steps is faster but rougher">Steps <input type="number" id="image-steps" min="4" max="50" value="14"></label>
          <label><input type="checkbox" id="image-transparent"> Transparent</label>
          <select id="image-source" title="What an edit sends to the image model">
            <option value="canvas">Edit: whole canvas</option>
            <option value="selected">Edit: selected layer</option>
            <option value="layers">Edit: each visible layer</option>
          </select>
          <label title="Attach the canvas to chat messages; needs a vision-capable text model"><input type="checkbox" id="image-vision" checked> AI sees image</label>
        </div>
        <%-- Filled by renderMediaParams from the selected model's own parameter list --%>
        <div id="video-ai-controls" class="image-ai-controls hidden"></div>
        <div id="model3d-ai-controls" class="image-ai-controls hidden"></div>
        <%-- The Audio Studio's voice settings; loadVoiceOptions fills the voices from the speech model's server --%>
        <div id="audio-ai-controls" class="image-ai-controls hidden">
          <select id="audio-voice-select" data-param="voice" title="A voice of the library on the speech model server"><option value="">🗣 Voice: default</option></select>
          <button type="button" class="p-btn" onclick="showVoices()" title="The voice library: listen, clone a voice from a recording, delete">🎙 Voices…</button>
          <input type="text" id="audio-instructions" data-param="instructions" class="media-text-field" placeholder="Describe a voice (with Voice: default)" title="Makes a voice up from a description, e.g. a warm young woman, calm and clear. Used only when Voice is default.">
          <select id="audio-language" data-param="language" title="Language of the voice-over. Voice Over translates the typed text into it first; in the chat the AI writes the script in it">
            <option value="">🌐 Language: as written</option>
<% for (java.util.Map.Entry<String, String> l : ing.aether.tools.ai.AudioWorker.LANGUAGES.entrySet()) { %>
            <option value="<%=l.getKey()%>">🌐 <%=l.getValue()%></option>
<% } %>
          </select>
          <select id="audio-format" data-param="format" title="Audio format of the saved file">
            <option value="mp3">Format: MP3</option>
            <option value="wav">Format: WAV</option>
            <option value="opus">Format: Opus</option>
            <option value="aac">Format: AAC</option>
            <option value="flac">Format: FLAC</option>
          </select>
          <label title="Speaking speed; only some speech models honour it">Speed <input type="number" id="audio-speed" data-param="speed" min="0.5" max="2" step="0.05" placeholder="1"></label>
        </div>
        <%-- Outside #ai-selectors as well: menu.jsp regenerates that block --%>
        <div id="task-options" class="task-options hidden">
          <label title="The AI proposes a Definition of Done and a todo list; it starts working after you approve"><input type="checkbox" id="task-plan-gate" checked> Approve plan first</label>
          <select id="task-reviewer-select" class="model-select" title="Model that reviews the work before the task may finish"></select>
        </div>
        </div>
        </div>
        <div id="ai-status" class="ai-status hidden"></div>
        <div id="mention-popup" class="mention-popup hidden"></div>
        <div id="image-order-strip" class="image-order-strip hidden" title="Pictures the image agent receives, in this order. Refer to them as image 1, image 2 in your prompt"></div>
        <div id="character-bar" class="character-bar hidden">
          <select id="character-select" class="model-select" title="Character the next passage focuses on" onchange="onCharacterChange()"><option value="">Narrator</option></select>
          <button type="button" id="character-resync" class="character-resync" onclick="syncCharacters(true)" title="Re-read the characters from AGENTS.md">↻</button>
        </div>
        <div class="prompt-btns" id="agent-commands">
          <!-- Agent specific buttons will be populated here -->
        </div>
        <div id="selection-preview" class="selection-preview hidden">
          <div class="selection-header">
            <span>Selection</span>
            <span class="selection-clear" role="button" tabindex="0" onclick="clearEditorSelection()" title="Clear Selection">✕</span>
          </div>
          <div id="selection-text" class="selection-text"></div>
        </div>
        <div id="terminal-attach-chip" class="selection-preview hidden">
          <div class="selection-header">
            <span>Terminal output attached</span>
            <span class="selection-clear" role="button" tabindex="0" onclick="clearTerminalContext()" title="Remove attachment">✕</span>
          </div>
          <div id="terminal-attach-text" class="selection-text"></div>
        </div>
        <div id="chat-pictures" class="chat-pictures hidden"></div>
        <div id="chat-note" class="ai-status hidden" role="status"></div>
        <div class="chat-input-area">
          <textarea rows="1" aria-label="Message to the AI" class="chat-input" id="chat-input" placeholder="Ask AI..." title="Enter sends, Shift+Enter starts a new line"></textarea>
          <div class="chat-tools">
            <button type="button" class="chat-tool" onclick="document.getElementById('chat-picture-file').click()" title="Add a picture (or paste one)" aria-label="Add a picture">
              <svg viewBox="0 0 24 24"><path d="M21 19V5c0-1.100-.9-2-2-2H5c-1.100 0-2 .9-2 2v14c0 1.100.9 2 2 2h14c1.100 0 2-.9 2-2zM8.500 13.500l2.500 3.010L14.500 12l4.500 6H5l3.500-4.500z"/></svg>
            </button>
            <button type="button" class="chat-tool hidden" id="dictate-btn" onclick="toggleDictation()" title="Dictate: speak, then press again" aria-label="Dictate" aria-pressed="false">
              <svg viewBox="0 0 24 24"><path d="M12 14c1.660 0 3-1.340 3-3V5c0-1.660-1.340-3-3-3S9 3.340 9 5v6c0 1.660 1.340 3 3 3zm5-3c0 2.760-2.240 5-5 5s-5-2.240-5-5H5c0 3.530 2.610 6.430 6 6.920V21h2v-3.080c3.390-.49 6-3.390 6-6.920h-2z"/></svg>
            </button>
          </div>
          <input type="file" id="chat-picture-file" accept="image/*" multiple class="hidden" aria-label="Pictures for the message">
          <button class="send-btn" id="send-btn" onclick="sendChatMessage()" title="Send (Enter)" aria-label="Send">➤</button>
          <button class="send-btn hidden" id="steer-interrupt-btn" onclick="sendSteerInterrupt()" title="Interrupt the current answer and apply this message now">⚡</button>
          <button class="send-btn hidden" id="stop-btn" onclick="stopAiActivity()" title="Stop AI">⏹</button>
        </div>
      </div>
    </div>
  </div>

  <div id="terminal">
    <div class="term-header" onclick="toggleTerminal()">
      <span class="prompt-path" id="term-title">Terminal</span>
      <span class="term-actions">
        <label onclick="event.stopPropagation()"><input type="checkbox" id="term-ai-monitor" checked> AI on error</label>
        <button class="explorer-action-btn term-attach-btn" onclick="event.stopPropagation(); attachTerminalContext()" title="Attach last command output to the next chat message">Attach to chat</button>
      </span>
    </div>
    <div class="term-body" id="term-body"></div>
  </div>
</div>

<div id="permission-modal" class="modal hidden">
  <div class="modal-content">
    <div class="modal-header">
      <h3 id="permission-title">🤖 AI Tool Permission</h3>
    </div>
    <div class="modal-body">
      <p id="permission-msg">The AI agent wants to perform an action.</p>
      <div id="permission-details" class="permission-details"></div>
      <input type="text" id="permission-reason" class="review-reason-input" placeholder="Reason if denying (optional, guides the AI)...">
    </div>
    <div class="buttonContainer">
      <button class="cancel-btn" onclick="respondPermission(false)">Deny</button>
      <button class="save-btn hidden" id="permission-always-btn" onclick="respondPermission(true, true)" title="Allow, and let this run use the same tool without asking again">Always (this run)</button>
      <button class="save-btn" onclick="respondPermission(true)">Allow</button>
    </div>
  </div>
</div>

<div id="run-changes-modal" class="modal hidden" onclick="if(event.target===this)this.classList.add('hidden')">
  <div class="modal-content run-changes-content">
    <div class="modal-header">
      <h3>Changes made by this run</h3>
    </div>
    <div class="modal-body" id="run-changes-body"></div>
    <div class="buttonContainer">
      <button class="cancel-btn" onclick="document.getElementById('run-changes-modal').classList.add('hidden')">Close</button>
    </div>
  </div>
</div>

<div class="mobile-nav-indicator" id="mobile-nav">
  <div class="dot active"></div>
  <div class="dot"></div>
  <div class="dot"></div>
</div>

<footer><div><div>Aether, Intelligent Node Gateway.<br>Licensed under the <a href="LICENSE">MIT License</a>.</div></div></footer>

<!-- Hidden inputs to satisfy scriptlib.js legacy logic if it scans for them -->
<input id="menucb" type="checkbox" style="display:none">
<label id="menubtn" for="menucb" style="display:none"><div></div></label>

<dialog id="new-item-dialog">
  <form method="dialog">
    <h3 id="dialog-title">New File</h3>
    <div class="dialog-body">
      <input type="text" id="new-item-name" placeholder="Name..." class="dialog-input" aria-label="Name">
      <div id="new-item-hint" class="admin-note" role="status"></div>
    </div>
    <div class="buttonContainer">
      <button type="submit" value="cancel" class="cancel-btn">Cancel</button>
      <button type="submit" value="create" id="new-item-submit">Create</button>
    </div>
  </form>
</dialog>

<dialog id="quick-open" class="quick-open" onclick="if(event.target===this)this.close()">
  <input type="text" id="quick-text" class="dialog-input" placeholder="Open a file: a few letters of its name or folder" aria-label="Open a file" autocomplete="off" autocapitalize="off" spellcheck="false">
  <div id="quick-list" class="quick-list" role="listbox"></div>
  <div id="quick-note" class="admin-note" role="status"></div>
</dialog>

<dialog id="confirm-dialog">
  <form method="dialog">
    <h3 id="confirm-title">Confirm</h3>
    <div class="dialog-body"><span id="confirm-message"></span></div>
    <div class="buttonContainer">
      <button type="submit" value="cancel" class="cancel-btn" id="confirm-cancel">Cancel</button>
      <button type="submit" value="ok" id="confirm-ok">OK</button>
    </div>
  </form>
</dialog>

<dialog id="dialog">
  <div id="dialog-content"></div>
</dialog>

<div id="notification-container" class="notification-container" popover="manual"></div>

<script id="pageScript">
const workspace = document.getElementById('workspace');
if (workspace) {
  const dots = document.querySelectorAll('.dot');
  workspace.addEventListener('scroll', () => {
    const index = Math.round(workspace.scrollLeft / workspace.clientWidth);
    dots.forEach((d, i) => d.classList.toggle('active', i === index));
  });
}

function toggleProfileMenu(event) {
  event.stopPropagation();
  const dropdown = document.getElementById('profile-dropdown');
  if (dropdown) dropdown.classList.toggle('show');
}

window.addEventListener('click', () => {
  const dropdown = document.getElementById('profile-dropdown');
  if (dropdown) dropdown.classList.remove('show');
  const runs = document.getElementById('runs-dropdown');
  if (runs) runs.classList.remove('show');
});

<% if (bean.getAccount()==null) { %>
makeRequest('welcome','');
<% } else { %>
window.aetherUser = "<%=bean.getUserKey()%>";
window.storageNames = <%=ing.aether.web.AjaxText.script(bean.getStorageNames())%>;
window.aetherVapidKey = "<%=ing.aether.tools.push.WebPush.publicKey()%>";
initAppState();
<% } %>
</script>
</body>
</html>
