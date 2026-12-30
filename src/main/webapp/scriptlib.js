

let menu,menucb,menubtn,panel;

function makeRequest(url,data,savingState,callback) 
{
  var httpRequest;

  if (window.XMLHttpRequest) 
  {
    httpRequest = new XMLHttpRequest();
    if (httpRequest.overrideMimeType) 
    {
      httpRequest.overrideMimeType('text/xml');
    }
  }

  if (!httpRequest) 
  {
    // Native on purpose: without XMLHttpRequest the app cannot run at all, so the styled dialog is not dependable here
    alert('Please use a modern browser!');
    return false;
  }
  httpRequest.onreadystatechange=function()
  {
    if (httpRequest.readyState == 4)
    {
      alertContents(httpRequest);
      if (typeof callback === 'function') callback(httpRequest);
    }
  };
  var saveState=savingState;
  if (history)
  {
    if (saveState && history.state && history.state.url && history.state.data) if (history.state.url==url && history.state.data==data) saveState=false;
    if (saveState) history.replaceState({url:url,data:data}, "", "/" + url);
  }
  if(!menu)menu=document.getElementById('menu');
  if (menu)
  {
   var mItems=menu.getElementsByTagName('li');
   for (var i=0,ni=mItems.length;i<ni;i++)
   {
    var page=mItems[i].getAttribute('page');
    if (page)mItems[i].classList.toggle("select",page==url);
   }
  }
  if(!menucb)menucb=document.getElementById('menucb');
  if (menucb)menucb.checked=false;
  // Always this host, by name: "/" and a url that begins with one would name another, and its answer would run here
  httpRequest.open('POST',window.location.origin+'/'+url+'?ajaxcall=1', true);
  httpRequest.setRequestHeader('Content-Type', 'application/x-www-form-urlencoded');
  httpRequest.send(data);
}

function ajaxSubmit(url,form,saveState,callback)
{
  var eleme=form.elements;
  var data='';
  for (var i=0;i<eleme.length;i++)
  {
    var item=eleme[i];
    if (item.tagName=='INPUT')
    {
      if (item.type=='checkbox')
      {
        if (item.checked && item.name!='')data+=item.name+'='+encodeURIComponent(item.value)+'&';
      } else if (item.name!='')
        data+=item.name+'='+encodeURIComponent(item.value)+'&';
      if (item.type=='password')item.value='';
    } else if (item.tagName=='SELECT')
    {
      if (item.name!='')
        data+=item.name+'='+encodeURIComponent(item.value)+'&';
    } else if (item.tagName=='TEXTAREA')
    {
    	data+=item.name+'='+encodeURIComponent(item.value)+'&';
    }
  }
  makeRequest(url,data,saveState,callback);
  return false;
}

function checkExpansion(root) {
  const expandTarget = window.expandTarget;
  const workingDir = window.workingDir;
  const openedFile = currentFileUrl || window.openedFile;
  const expandParents = window.expandParents || [];
  
  if (!expandTarget && !workingDir && !openedFile && expandParents.length === 0) return;

  const items = root.querySelectorAll('.tree-folder, .tree-provider, .file-item');
  items.forEach(el => {
    const url = el.dataset.url;
    const itemId = el.dataset.id || url; 
    if (!url) return;

    // Apply highlight if this is the working directory
    if ((url === workingDir || itemId === workingDir) && !el.classList.contains('file-item')) {
      el.classList.add('selected');
    }

    // Apply highlight if this is the opened file
    if (currentFileUrl && (url === currentFileUrl || itemId === currentFileUrl) && el.classList.contains('file-item')) {
      el.classList.add('opened');
    }

    // Check if this item is in the expandParents list (explicit hierarchy from server)
    // Normalize by stripping trailing slashes for robust matching
    const itemIdNorm = itemId.endsWith('/') ? itemId.slice(0, -1) : itemId;
    const urlNorm = url.endsWith('/') ? url : url; // url is already handled by startsWith logic usually

    const isExplicitParent = expandParents.some(p => {
      const pNorm = p.endsWith('/') ? p.slice(0, -1) : p;
      return pNorm === itemIdNorm || pNorm === url;
    });

    // Fallback expansion for parent of the expandTarget or openedFile (prefix matching)
    // Normalize for prefix check (ensure trailing slash)
    const normalizedUrl = url.endsWith('/') ? url : url + '/';
    const normalizedId = itemId.endsWith('/') ? itemId : itemId + '/';
    
    const isTargetParent = expandTarget && 
                           (expandTarget.startsWith(normalizedUrl) || expandTarget.startsWith(normalizedId)) &&
                           (expandTarget.length > url.length || expandTarget.length > itemId.length);

    const isOpenedParent = openedFile && 
                           (openedFile.startsWith(normalizedUrl) || openedFile.startsWith(normalizedId)) &&
                           (openedFile.length > url.length || openedFile.length > itemId.length);
    
    // The project itself is shown open
    const isProject = !el.classList.contains('file-item') && (url === workingDir || itemId === workingDir);
    if ((isExplicitParent || isTargetParent || isOpenedParent || isProject) && el.classList.contains('collapsed')) {
      const content = el.nextElementSibling;
      if (content && (content.classList.contains('folder-content') || content.tagName == 'UL')) {
        const tempId = content.id || 'tree-' + Math.random().toString(36).substr(2, 9);
        content.id = tempId;
        el.classList.add('loading');
        makeRequest('tree/' + encodePath(itemId), 'targetId=' + tempId, false);
        el.classList.remove('collapsed');
        content.classList.remove('collapsed');
      }
    }
  });
}

function showNotification(message, duration = 3000) {
  const container = document.getElementById('notification-container');
  if (!container) return;

  const notification = document.createElement('div');
  notification.className = 'notification';
  notification.textContent = message;

  container.appendChild(notification);

  // Re-raise into the top layer so the toast paints above any modal dialog opened
  // since the last notification. hide+show re-adds it as the topmost top-layer element.
  if (typeof container.showPopover === 'function')
  {
    try { container.hidePopover(); } catch (e) {}
    try { container.showPopover(); } catch (e) {}
  }

  setTimeout(() => {
    notification.classList.add('fade-out');
    notification.addEventListener('animationend', () => {
      notification.remove();
      // Leave the top layer once the last toast is gone
      if (!container.firstChild && typeof container.hidePopover === 'function')
      {
        try { container.hidePopover(); } catch (e) {}
      }
    });
  }, duration);
}

function alertContents(httpRequest) 
{
  var statdiv=document.getElementById("logstat");
  if (httpRequest.readyState == 4) 
  {
    if (httpRequest.status == 200) 
    {
      if (statdiv) statdiv.innerHTML='';
      var xd=httpRequest.responseXML;
      console.log("DEBUG: AJAX response received", xd);
      // Not XML (a server error page, say): nothing to apply, and makeRequest's callback must still run
      if (!xd) return;
      
      var newMsgs=xd.getElementsByTagName('message');
      if (newMsgs.length>0)
      {
        var newMsg=newMsgs.item(0).firstChild.data;
        // An error stays longer: it can list the files that failed
        showNotification(newMsg, newMsg.indexOf('Error') === 0 ? 8000 : 3000);
      }

      var newHTMLs=xd.getElementsByTagName('replacehtml');
      console.log("DEBUG: Found " + newHTMLs.length + " <replacehtml> tags");
      
      const replacedElements = [];
      if (newHTMLs.length>0)
      for (var i=0;i<newHTMLs.length;i++)//>
      {
        var item=newHTMLs.item(i);
        var replacedId=item.getAttribute('id');
        var tagChange=document.getElementById(replacedId);
        console.log("DEBUG: Replacing HTML for ID: " + replacedId + (tagChange ? " (Found)" : " (NOT FOUND)"));
        if (tagChange)
        {
          var content = "";
          if (item.childNodes.length === 1 && (item.firstChild.nodeType === 3 || item.firstChild.nodeType === 4)) {
            content = item.firstChild.nodeValue;
          } else {
            content = item.textContent || item.text || "";
          }
          
          console.log("DEBUG: Processing ID: " + replacedId + ", Content length: " + content.length);
          if (replacedId === 'file-content-buffer') {
            console.log("DEBUG: Setting textarea value for file-content-buffer");
            tagChange.value = content;
            const filenameEl = document.getElementById('current-filename');
            if (filenameEl) filenameEl.classList.remove('loading');
          } else {
            tagChange.innerHTML = content;
            replacedElements.push(tagChange);
          }
          
          // Remove loading state from parent folder/provider
          const parentItem = tagChange.previousElementSibling;
          if (parentItem && parentItem.classList.contains('loading')) {
            parentItem.classList.remove('loading');
          }
        }
      }
      if (window.sr)window.sr.sync();
      var newCmds=xd.getElementsByTagName('command');
      if (newCmds.length>0)
      for (var i=0;i<newCmds.length;i++)
      {
       var item=newCmds.item(i).firstChild.data;
       if ('refresh'==item) window.location.href=window.location.href;
       if ('home'==item) window.location.href='/';
       if ('historyback'==item) window.history.back();
       else if ('initMenu'==item)
       {
    	 initMenu();
         renderStartPage();
      } else if ('initAIUI'==item)
       {
         if (typeof onAgentChange === 'function') onAgentChange();
       } else if ('initList'==item && initList)initList();
      }
      var newScripts=xd.getElementsByTagName('script');
      if (newScripts.length>0)
      for (var i=0;i<newScripts.length;i++)
      {
       var item=newScripts.item(i);
       var scriptId=item.getAttribute('id');
       if (scriptId)
       {
        var scp=document.getElementById(scriptId);
        if (scp)scp.parentNode.removeChild(scp);
       }
       var scrp=document.createElement("script");
       if (scriptId)scrp.id=scriptId;
       var src=item.getAttribute('src');
       if (src) scrp.src=src;
       else scrp.innerHTML=newScripts.item(i).textContent;
       document.body.appendChild(scrp); 
      }
      
      // Perform expansion checks AFTER scripts have potentially set window.expandTarget
      replacedElements.forEach(el => {
        if (el.id === 'menu' || el.id.startsWith('tree-')) {
          checkExpansion(el);
        }
      });
      
    } else 
    {
//    alert('There was a problem with the request.');
    }
  } else if (statdiv)
  {
    if (httpRequest.readyState == 0)
    {
      statdiv.innerHTML="Ready.";
    } else if (httpRequest.readyState == 1) 
    {
      statdiv.innerHTML="Connecting...";
    } else if (httpRequest.readyState == 2) 
    {
      statdiv.innerHTML="Connected.";
    } else if (httpRequest.readyState == 3) 
    {
      statdiv.innerHTML="Transfering...";
    }
  }
}

var timeoutHanler=[];
var intervalHandler=[];

function clearTimer()
{
 while (timeoutHanler.length>0)clearTimeout(timeoutHanler.pop());
 while (intervalHandler.length>0)clearInterval(intervalHandler.pop());
}

function toggleMenu()
{
 if (menu && menu.classList.contains("floatmenu"))
  menu.classList.toggle("close");
}

function showMenu(show)
{
 if (menu && menu.classList.contains("floatmenu"))
  menu.classList.toggle("close",!show);
}

function stateChange(event)
{
 makeRequest(event.state.url,event.state.data,false);
}

function clearPanel(loading)
{
  if(!panel)return;
  while (panel.firstChild)panel.removeChild(panel.lastChild);
  if (loading)panel.innerHTML='<div class="loadsign"><div></div>Loading...</div>';
}

function clearSessionState(keepPanel)
{
  if (pendingEditReview) resolveEditReview(false, true);
  // Settings and the like belong to the login that has ended: they do not stay open over the sign-in page
  const dialog = document.getElementById('dialog');
  if (dialog && dialog.open) dialog.close();
  const unsaved = documentChanged();
  const kept = keepDraft();
  if (unsaved && kept) showNotification('You are signed out. Your unsaved text is kept in this browser and comes back when you sign in again.', 15000);
  if (saveTimeout) clearTimeout(saveTimeout);
  saveTimeout = null;
  // Text that could not be kept stays in the (hidden) editor and is saved after the next login
  if (!unsaved || kept)
  {
    openDoc = null;
    editorDocUrl = null;
    blankEditor();
  }
  openTurn++;
  hideDocBar();
  setFileName(null);
  setSaveStatus('');
  currentFileUrl = null;
  window.openedFile = null;
  window.workingDir = null;
  window.expandTarget = null;
  showView('browser');
  if (!keepPanel) clearPanel(false);
  // The next user of this page gets a connection, a terminal and a chat of their own
  closeTerminal();
  webDisconnect();
  renderChatHistory(null);
}

let messageListener=false;
let lastLoginSignal=0;

function setMessageListener(fnc)
{
 messageListener=fnc;
}

// The auth popup reports success by postMessage, but iOS Safari drops window.opener
// across the cross-origin trip through Google, so it also writes a same-origin storage
// ping that reaches every other tab regardless. Either channel may arrive (or both),
// and the handler must run only once.
function signalLoginCheck()
{
 const now=Date.now();
 if (now-lastLoginSignal<3000) return;
 lastLoginSignal=now;
 // Signing in brings a new session: the connection of this page still belongs to the one before
 if (wsTarget)
 {
  webDisconnect();
  webConnect();
 }
 if (messageListener)messageListener({data:'checkLogin'});
}

window.addEventListener("DOMContentLoaded",function()
{
 window.addEventListener('touchstart', function(e)
 {
  var touch = e.touches[0];
  window.touchStartEdge = (touch.clientX < 20 || touch.clientX > window.innerWidth - 20);
 }, { passive: true });
 window.addEventListener('touchmove', function(e)
 {
  if (window.touchStartEdge) e.preventDefault();
 }, { passive: false });
 if (history) history.pushState(null, "", window.location.href);
 window.addEventListener('popstate', function()
 {
  if (history) history.pushState(null, "", window.location.href);
 });
 window.addEventListener('message',function(e)
 {
  if (!e.origin.includes(window.location.hostname)) return;
  if (e.data=='checkLogin') signalLoginCheck();
  else if (messageListener)messageListener(e);
 },false);
 window.addEventListener('storage',function(e)
 {
  if (e.key=='aetherLoginPing' && e.newValue) signalLoginCheck();
 },false);
 header=document.getElementById('header');
 panel=document.getElementById('panel');
});
function initMenu()
{
 if(!menu)menu=document.getElementById('menu');
 if(!menu)return;
 if(!menubtn)menubtn=document.getElementById('menubtn');
 var lis=menu.getElementsByTagName("li");
 if (lis.length>0)
 {
  if (menubtn)menubtn.style.display="";
  for (var i=0;i<lis.length;i++)
  {
   var page=lis[i].getAttribute('page');
   if (!page)continue;
   lis[i].addEventListener('click',function(event)
   {
    webDisconnect();
    var pagt=event.currentTarget.getAttribute('page');
    if (pagt=="logout") clearSessionState();
    else clearPanel(true);
    clearTimer();
    makeRequest(pagt,'',pagt!="logout");
    },false);
  }
 } else
 {
  if (menubtn)menubtn.style.display="none";
 }
 
 const agentSelect = document.getElementById('agent-select');
 if (agentSelect && agentSelect.dataset.agents) 
 {
  try 
  {
    aiAgents = JSON.parse(agentSelect.dataset.agents);
  } catch (e) 
  {
    console.log('Error parsing AI agents data');
  }
 }
 if (typeof onAgentChange === 'function') onAgentChange();
 restoreAIConfig();
 if (typeof requestChatSyncIfEmpty === 'function') requestChatSyncIfEmpty();
}


var ws,wsTarget,wsOpenCallBack,wsMessageCallBack,wsCloseCallBack,reconnect,wsFailCount;

function webSocketInit(target,openCallback,messageCallback,closeCallback)
{
  wsTarget=target;
  wsOpenCallBack=openCallback;
  wsMessageCallBack=messageCallback;
  wsCloseCallBack=closeCallback;
  wsFailCount=0;
  webConnect();
}

function webConnect()
{
 if (!window.WebSocket)if(!window.MozWebSocket)showAlert("WebSocket is not supported by this browser.");
 if (ws)
 {
  if (ws.readyState === 0 || ws.readyState === 1) return;
 }
 var port=document.location.port;
 var location=document.location.protocol.replace('http','ws')+"//"+document.location.hostname+":"+port+"/socket/"+wsTarget;
 if (ws)
 {
  if (ws.readyState === 1) ws.close();
  else if (ws.readyState === 0) ws.close();
  ws = null;
 }
 reconnect=true;
 wsUser=null;
 if (window.WebSocket)ws=new WebSocket(location);
 else if (window.MozWebSocket)ws=new MozWebSocket(location);
 if (ws)
 {
  ws.onopen=function(ev){wsFailCount=0;if(wsOpenCallBack)wsOpenCallBack();};
  ws.onmessage=wsMessageCallBack;
  ws.onclose=wsClose;
  ws.onerror=wsClose;
 }
}

function webDisconnect()
{
 if (ws)
 {
  if (ws.readyState === 1) ws.close();
  else if (ws.readyState === 0) ws.close();
  ws = null;
 }
 reconnect=false;
}

// The server closes a socket it has no HTTP session for, which happens after a hot redeploy: one ordinary request
// brings the session back (this path answers with nothing and changes nothing), then the socket can be opened again.
// A socket that opened counts as a success for wsFailCount, so these attempts are counted apart
const WS_NO_SESSION = 4401;
let wsNoSessionTries = 0;
let wsNoSessionSince = 0;

function wakeWsSession()
{
  const now = Date.now();
  if (now - wsNoSessionSince > 60000)
  {
    wsNoSessionSince = now;
    wsNoSessionTries = 0;
  }
  wsNoSessionTries++;
  if (wsNoSessionTries > 5)
  {
    reconnect = false;
    showNotification('The connection to the server was lost. Please reload the page.', 15000);
    return;
  }
  const again = function() { setTimeout(webConnect, 500); };
  fetch('/image/wake', { credentials: 'same-origin' }).then(again, again);
}

function wsClose(event)
{
 if (event.target==ws)
 {
  ws=false;
  if (wsCloseCallBack)wsCloseCallBack();
  if (reconnect)
  {
   if (event.code===WS_NO_SESSION)
   {
    wakeWsSession();
    return;
   }
   wsFailCount++;
   if (wsFailCount<5) setTimeout(webConnect,1000);
   else setTimeout(webConnect,15000);
  }
 }
}

let editor;
let ghostMarker = null;

function initEditor() {
  const container = document.getElementById('editor-container');
  if (!container || editor) return;
  editor = CodeMirror(container, {
    mode: "markdown",
    theme: "aether",
    lineNumbers: true,
    spellcheck: true,
    autocorrect: true,
    autocapitalize: true,
    extraKeys: {
      "Ctrl-Space": "autocomplete",
      "Tab": handleTabKey,
      "Shift-Tab": "indentLess",
      "Esc": function() { tabLeaves = true; },
      "Enter": function(cm) { return /markdown/.test(cm.getMode().name) ? cm.execCommand('newlineAndIndentContinueMarkdownList') : CodeMirror.Pass; },
      "Ctrl-/": "toggleComment",
      "Cmd-/": "toggleComment"
    }
  });
  editor.getInputField().setAttribute('aria-label', 'Text of the open file');
  editor.on('cursorActivity', updateCursorPlace);
  editor.on('keydown', function(cm, e)
  {
    if (e.key === 'Tab' && tabLeaves) e.codemirrorIgnore = true; // the browser moves on to the next field
    else if (e.key !== 'Escape' && e.key !== 'Shift') tabLeaves = false;
  });
  editor.on('focus', function() { tabLeaves = false; });
  editor.on('change', triggerAutoSave);
  editor.on('change', scheduleMarkdownRender);
  editor.on('cursorActivity', updateSelectionPreview);
}

let lastHadSelection = false;
function updateSelectionPreview() {
  const preview = document.getElementById('selection-preview');
  const textEl = document.getElementById('selection-text');
  if (!preview || !textEl || !editor) return;

  const selection = editor.getSelection();
  if (selection && selection.trim().length > 0) {
    textEl.textContent = selection;
    preview.classList.remove('hidden');
  } else {
    preview.classList.add('hidden');
  }

  // Re-render command buttons only when selection presence flips, not on every cursor move
  const hasSelection = !!(selection && selection.trim().length > 0);
  if (hasSelection !== lastHadSelection)
  {
    lastHadSelection = hasSelection;
    renderAgentCommands();
  }
}

function clearEditorSelection() {
  if (!editor) return;
  editor.setSelection(editor.getCursor());
  updateSelectionPreview();
}

// Escape, then Tab, leaves the editor: without that nobody working by keyboard would ever get out of it
let tabLeaves = false;

function handleTabKey(cm) {
  if (cm.state.currentGhostText && ghostMarker) {
    const cursor = cm.getCursor();
    cm.replaceRange(cm.state.currentGhostText, cursor);
    clearGhostText();
  } else if (cm.getSelection().indexOf('\n') >= 0 || (!cm.getOption('lineNumbers') && /^\s*([-*+]|\d+\.)\s/.test(cm.getLine(cm.getCursor().line)))) {
    cm.execCommand('indentMore');
  } else {
    cm.execCommand(cm.getOption('indentWithTabs') ? 'insertTab' : 'insertSoftTab');
  }
}

function clearGhostText() {
  if (ghostMarker) { ghostMarker.clear(); ghostMarker = null; }
  if (editor) editor.state.currentGhostText = null;
}

function insertPrompt(text) {
  const chatInput = document.querySelector('.chat-input');
  if (chatInput) chatInput.value = text;
  growChatInput();
}

function toggleFolder(element) {
  element.classList.toggle('collapsed');
  const content = element.nextElementSibling;
  if (content && (content.classList.contains('folder-content') || content.tagName == 'UL')) {
    content.classList.toggle('collapsed');
  }
}

// ===== Explorer: row-by-row updates =====
// The server watches the folders this explorer shows expanded (tree_watch) and sends only what changed in them
// (tree_change): Drive through its change feed, local disk through a watch service, SSH by listing again every
// few seconds, and Aether's own operations right away. Rows are patched in place, so expanded folders, ticks and
// the scroll position stay. A folder is known by the key its listing was requested with: its id, else its path.
let treeWatchTimer = null;
let treeWatchSent = '';
// TreeWatcher.MAX_FOLDERS: the server watches no more folders than this per explorer
const TREE_WATCH_MAX = 60;

function treeFolderKey(li)
{
  return li.dataset.id || li.dataset.url;
}

function treeFolderLi(key)
{
  const items = document.querySelectorAll('#menu li.tree-folder, #menu li.tree-provider');
  for (let i = 0; i < items.length; i++) if (treeFolderKey(items[i]) === key || items[i].dataset.url === key) return items[i];
  return null;
}

function expandedTreeFolders()
{
  const out = [];
  document.querySelectorAll('#menu li.tree-folder:not(.collapsed), #menu li.tree-provider:not(.collapsed)').forEach(function(li) { out.push(treeFolderKey(li)); });
  return out;
}

// Tells the server which folders to watch; force resends after a reconnect, when the server forgot this socket
function sendTreeWatch(force)
{
  if (treeWatchTimer) clearTimeout(treeWatchTimer);
  treeWatchTimer = setTimeout(function()
  {
    treeWatchTimer = null;
    if (!ws || ws.readyState !== 1) return;
    const folders = expandedTreeFolders();
    const sig = folders.join('\n');
    if (!force && sig === treeWatchSent) return;
    treeWatchSent = sig;
    ws.send(JSON.stringify({ type: 'tree_watch', folders: folders }));
  }, 300);
}

// One tree row, the same markup tree.jsp writes; a folder comes with its (empty, collapsed) content list
function buildTreeItem(item)
{
  const type = Number(item.type);
  const li = document.createElement('li');
  li.dataset.url = item.path;
  li.dataset.id = item.id || item.path;
  li.dataset.type = type;
  li.title = item.name;
  li.setAttribute('onclick', 'treeItemClick(event)');
  const label = document.createElement('span');
  if (item.icon)
  {
    const img = document.createElement('img');
    img.src = item.icon;
    img.className = 'tree-icon';
    label.appendChild(img);
  }
  else label.appendChild(document.createTextNode(type === 3 ? '📄 ' : '📁 '));
  label.appendChild(document.createTextNode(item.name));
  const kebab = document.createElement('span');
  kebab.className = 'tree-kebab';
  kebab.setAttribute('onclick', 'event.stopPropagation();showItemMenu(event, this)');
  kebab.textContent = '⋮';
  if (type === 3)
  {
    li.className = 'file-item';
    const tick = document.createElement('input');
    tick.type = 'checkbox';
    tick.className = 'ctx-toggle';
    tick.setAttribute('onclick', 'event.stopPropagation()');
    label.className = 'tree-file-name';
    li.appendChild(tick);
    li.appendChild(label);
    li.appendChild(kebab);
    return [li];
  }
  li.className = 'tree-folder collapsed';
  li.dataset.pinnable = item.pinnable ? 'true' : 'false';
  label.className = 'tree-folder-name';
  li.appendChild(label);
  li.appendChild(kebab);
  const ul = document.createElement('ul');
  ul.className = 'folder-content collapsed';
  return [li, ul];
}

// Same order as BrowseBean: folders before files, then by name ignoring case
function treeRowBefore(type, name, li)
{
  const t = Number(li.dataset.type);
  if (t !== type) return type < t;
  return name.toLowerCase() < (li.getAttribute('title') || '').toLowerCase();
}

function treeApplyChanges(changes)
{
  if (!changes || !changes.length) return;
  let touched = false;
  changes.forEach(function(c)
  {
    const folder = treeFolderLi(c.parent);
    const list = folder ? folder.nextElementSibling : null;
    if (!list || list.tagName !== 'UL') return;
    const rows = Array.prototype.filter.call(list.children, function(el) { return el.tagName === 'LI'; });
    if (c.op === 'remove')
    {
      rows.forEach(function(li)
      {
        if (li.dataset.url !== c.path) return;
        const content = li.nextElementSibling;
        if (li.dataset.type != 3 && content && content.tagName === 'UL') content.remove();
        li.remove();
        touched = true;
      });
    }
    else if (c.op === 'add' && c.item)
    {
      if (rows.some(function(li) { return li.dataset.url === c.item.path; })) return;
      const type = Number(c.item.type);
      let before = null;
      for (let i = 0; i < rows.length && !before; i++) if (treeRowBefore(type, c.item.name, rows[i])) before = rows[i];
      buildTreeItem(c.item).forEach(function(node) { list.insertBefore(node, before); });
      touched = true;
    }
  });
  if (touched)
  {
    updateTickBar();
    updateImageOrderStrip();
  }
}

// List one folder again (and open it), the way a click on it does
function reloadTreeFolder(li)
{
  const content = li.nextElementSibling;
  if (!content || content.tagName !== 'UL') return;
  if (!content.id) content.id = 'tree-' + Math.random().toString(36).substr(2, 9);
  li.classList.add('loading');
  makeRequest('tree/' + encodePath(treeFolderKey(li)), 'targetId=' + content.id, false);
  if (li.classList.contains('collapsed')) toggleFolder(li);
}

// After an explorer operation (rename, move, delete, new): the changed rows already came over the WebSocket for
// watched folders. An open folder that is not watched (socket down) is listed again; expand also opens a closed
// one, so a new folder is seen where it was made
function treeOpDone(folders, expand)
{
  const watched = ws && ws.readyState === 1 ? treeWatchSent.split('\n') : [];
  (folders || []).forEach(function(key)
  {
    if (watched.indexOf(key) >= 0) return;
    const li = treeFolderLi(key);
    if (li && (expand || !li.classList.contains('collapsed'))) reloadTreeFolder(li);
  });
}

// ----- Ticked files: besides going to the AI, they can be moved or deleted together -----
function tickedPaths()
{
  const out = [];
  document.querySelectorAll('#menu .ctx-toggle:checked').forEach(function(cb)
  {
    const li = cb.closest('li');
    if (li && li.dataset.url && !li.classList.contains('tree-row-busy')) out.push(li.dataset.url);
  });
  return out;
}

// ----- A file operation at work -----
// The server answers only when all of it is done, and on Google Drive every file is its own call. Until then a line
// above the tree says what is going on, the rows involved pulse and drop out of the ticked files, so they cannot go
// into a second operation, and the folder receiving something shows its spinner. Several can run at once.
let treeBusyOps = [];

function updateTreeBusy()
{
  const bar = document.getElementById('tree-busy');
  const text = document.getElementById('tree-busy-text');
  if (!bar) return;
  bar.classList.toggle('hidden', treeBusyOps.length === 0);
  if (text && treeBusyOps.length) text.textContent = treeBusyOps[treeBusyOps.length - 1];
}

function treeRowsOf(paths)
{
  return Array.from(document.querySelectorAll('#menu li')).filter(function(li) { return paths.indexOf(li.dataset.url) >= 0; });
}

function treeFolderName(key)
{
  const li = treeFolderLi(key);
  return li && li.getAttribute('title') ? li.getAttribute('title') : key.substring(key.lastIndexOf('/') + 1);
}

// rows: the explorer rows it is about, folder: the folder that receives something (both optional)
function treeOperation(url, data, text, rows, folder)
{
  const busy = rows || [];
  const target = folder ? treeFolderLi(folder) : null;
  busy.forEach(function(li) { li.classList.add('tree-row-busy'); });
  if (target) target.classList.add('loading');
  treeBusyOps.push(text);
  updateTreeBusy();
  updateTickBar();
  makeRequest(url, data, false, function(req)
  {
    busy.forEach(function(li) { li.classList.remove('tree-row-busy'); });
    if (target) target.classList.remove('loading');
    treeBusyOps.splice(treeBusyOps.indexOf(text), 1);
    updateTreeBusy();
    updateTickBar();
    if (req.status !== 200) showNotification('No answer from the server' + (req.status ? ' (' + req.status + ')' : '') + ': check the files before trying again.', 8000);
  });
}

function updateTickBar()
{
  const bar = document.getElementById('tick-bar');
  if (!bar) return;
  const n = tickedPaths().length;
  bar.classList.toggle('hidden', n === 0);
  const count = document.getElementById('tick-count');
  if (count) count.textContent = n + (n === 1 ? ' file ticked' : ' files ticked');
}

function untickAll()
{
  document.querySelectorAll('#menu .ctx-toggle:checked').forEach(function(cb) { cb.checked = false; });
  updateTickBar();
  updateImageOrderStrip();
}

// What the storage does with a deleted file, said before it happens
function deletionNote(path)
{
  if (path.indexOf('Google Drive ') === 0) return ' It goes to Google Drive\'s trash.';
  if (path.indexOf('Dropbox ') === 0) return ' Dropbox keeps deleted files for a while.';
  return ' This cannot be undone.';
}

function deleteTickedFiles()
{
  const paths = tickedPaths();
  if (!paths.length) return;
  const what = paths.length === 1 ? '"' + paths[0].substring(paths[0].lastIndexOf('/') + 1) + '"' : paths.length + ' ticked files';
  showConfirm('Delete ' + what + '?' + deletionNote(paths[0]), function()
  {
    deletingHere(paths);
    treeOperation('deleteitem/' + encodePath(paths[0]), 'paths=' + encodeURIComponent(JSON.stringify(paths)), 'Deleting ' + (paths.length === 1 ? pathName(paths[0]) : paths.length + ' files') + '…', treeRowsOf(paths));
  }, 'Delete');
}

function moveTickedFiles()
{
  const paths = tickedPaths();
  if (!paths.length) return;
  startMoveItem(paths.length === 1 ? paths[0] : null, paths.length === 1 ? paths[0].substring(paths[0].lastIndexOf('/') + 1) : paths.length + ' files', paths.length > 1 ? paths : null);
}

document.addEventListener('DOMContentLoaded', function()
{
  const menu = document.getElementById('menu');
  if (menu && window.MutationObserver) new MutationObserver(function()
  {
    sendTreeWatch(false);
    updateTickBar();
    describeTree();
  }).observe(menu, { childList: true, subtree: true, attributes: true, attributeFilter: ['class'] });
});

// ----- Searching: names or text, below the working directory or everywhere -----
let searchTurn = 0;
let searchDone = {};       // turn -> what to do with the answer

function askSearch(query, mode, everywhere, done)
{
  const turn = String(++searchTurn);
  searchDone[turn] = done;
  makeRequest('search', 'q=' + encodeURIComponent(query) + '&mode=' + mode + '&turn=' + turn + (everywhere ? '&everywhere=1' : ''), false, function()
  {
    // The answer has been handed over by search.jsp; still here, it never came
    if (searchDone[turn]) done({ q: query, mode: mode, hits: [], problems: ['the server did not answer'] });
    delete searchDone[turn];
  });
  return turn;
}

function searchArrived(answer)
{
  const done = searchDone[answer.turn];
  delete searchDone[answer.turn];
  if (done) done(answer);
}

function searchMode()
{
  const text = document.getElementById('search-in-text');
  return text && text.checked ? 'text' : 'name';
}

function searchFiles(query, everywhere)
{
  const box = document.getElementById('search-results');
  if (!box) return;
  if (!query.trim()) return closeSearch();
  box.textContent = '';
  box.classList.remove('hidden');
  document.getElementById('menu').classList.add('hidden');
  const wait = document.createElement('div');
  wait.className = 'search-note';
  wait.textContent = 'Searching…';
  box.appendChild(wait);
  const turn = askSearch(query, searchMode(), everywhere, function(answer) { if (String(searchTurn) === turn) showSearch(answer); });
}

function closeSearch()
{
  const box = document.getElementById('search-results');
  const input = document.getElementById('file-search');
  if (input) input.value = '';
  if (box) box.classList.add('hidden');
  document.getElementById('menu').classList.remove('hidden');
}

// What was found, with the query marked in it. Names and lines are text, never markup
function markedText(text, query)
{
  const out = document.createElement('span');
  const words = searchMode() === 'text' ? [query.trim()] : query.trim().split(/\s+/);
  const pattern = new RegExp(words.filter(Boolean).map(function(w) { return w.replace(/[.*+?^$(){}|[\]\\]/g, '\\$&'); }).join('|') || '$^', 'gi');
  let at = 0;
  text.replace(pattern, function(found, index)
  {
    if (!found) return found;
    out.appendChild(document.createTextNode(text.substring(at, index)));
    const mark = document.createElement('mark');
    mark.textContent = found;
    out.appendChild(mark);
    at = index + found.length;
    return found;
  });
  out.appendChild(document.createTextNode(text.substring(at)));
  return out;
}

function showSearch(answer)
{
  const box = document.getElementById('search-results');
  box.textContent = '';
  const files = [];
  answer.hits.forEach(function(h) { if (files.indexOf(h.path) < 0) files.push(h.path); });
  const note = function(text, link, run)
  {
    const div = document.createElement('div');
    div.className = 'search-note';
    div.textContent = text;
    if (link)
    {
      const b = document.createElement('button');
      b.type = 'button';
      b.className = 'link-btn';
      b.textContent = link;
      b.onclick = run;
      div.appendChild(document.createTextNode(' '));
      div.appendChild(b);
    }
    box.appendChild(div);
  };
  const count = answer.mode === 'text' ? answer.hits.length + (answer.partial ? '+' : '') + ' lines in ' + files.length + (files.length === 1 ? ' file' : ' files') : answer.hits.length + (answer.partial ? '+' : '') + ' found';
  note((answer.hits.length ? count : 'Nothing found') + (answer.everywhere ? ' in all storages.' : ' in ' + pathName(answer.project || '') + '.'), answer.everywhere ? null : 'Search everywhere', function() { searchFiles(answer.q, true); });
  (answer.problems || []).forEach(function(p) { note('⚠ ' + p); });
  let last = null;
  answer.hits.forEach(function(h)
  {
    const row = document.createElement('button');
    row.type = 'button';
    row.className = 'search-hit';
    row.title = (h.folder ? h.folder + '/' : '') + h.name;
    if (answer.mode === 'text')
    {
      if (last !== h.path)
      {
        const head = document.createElement('div');
        head.className = 'search-file';
        head.textContent = h.name;
        const small = document.createElement('small');
        small.textContent = ' ' + h.folder;
        head.appendChild(small);
        box.appendChild(head);
        last = h.path;
      }
      const no = document.createElement('b');
      no.textContent = h.line;
      row.appendChild(no);
      row.appendChild(markedText(h.text || '', answer.q));
    }
    else
    {
      row.appendChild(document.createTextNode(h.directory ? '📁 ' : '📄 '));
      row.appendChild(markedText(h.name, answer.q));
      const small = document.createElement('small');
      small.textContent = ' ' + h.folder;
      row.appendChild(small);
    }
    row.onclick = function() { openHit(h, answer); };
    box.appendChild(row);
  });
}

function openHit(h, answer)
{
  if (h.directory)
  {
    closeSearch();
    revealFolder(h.path);
    return;
  }
  if (!isSupportedFile(h.name))
  {
    showNotification('File type unsupported: ' + h.name);
    return;
  }
  openFile(h.path, h.name, function(loaded)
  {
    if (!loaded || !h.line) return;
    showView('editor');
    goToLine(h.line, answer.q);
  });
}

function goToLine(line, query)
{
  const text = editor.getLine(line - 1) || '';
  const at = query ? text.toLowerCase().indexOf(query.trim().toLowerCase()) : -1;
  if (at >= 0) editor.setSelection({ line: line - 1, ch: at }, { line: line - 1, ch: at + query.trim().length });
  else editor.setCursor(line - 1, 0);
  editor.scrollIntoView({ line: line - 1, ch: 0 }, 160);
}

// Opens the explorer down to a folder that a search found
function revealFolder(path)
{
  window.expandTarget = path + '/x';
  checkExpansion(document.getElementById('menu'));
  const li = treeFolderLi(path);
  if (li) li.scrollIntoView({ block: 'center' });
}

// ----- Quick open: Ctrl+P, a few letters, Enter -----
const RECENT_KEY = 'aether.recent.';
let quickHits = [];
let quickAt = 0;
let quickTimer = null;

function recentFiles()
{
  try { return JSON.parse(localStorage.getItem(RECENT_KEY + window.aetherUser)) || []; } catch (e) { return []; }
}

function rememberFile(url)
{
  const list = [url].concat(recentFiles().filter(function(u) { return u !== url; })).slice(0, 30);
  try { localStorage.setItem(RECENT_KEY + window.aetherUser, JSON.stringify(list)); } catch (e) {}
}

function openQuickOpen()
{
  const dialog = document.getElementById('quick-open');
  const input = document.getElementById('quick-text');
  if (!dialog || !input || dialog.open || document.body.classList.contains('logged-out')) return false;
  input.value = '';
  dialog.showModal();
  input.focus();
  quickSearch();
  return true;
}

function quickSearch()
{
  const input = document.getElementById('quick-text');
  const query = input.value.trim();
  clearTimeout(quickTimer);
  const recent = recentFiles().filter(function(u) { return u !== currentFileUrl && query.toLowerCase().split(/\s+/).every(function(w) { return u.toLowerCase().indexOf(w) >= 0; }); }).map(function(u)
  {
    const dir = pathDir(u);
    return { path: u, name: pathName(u), folder: window.workingDir && (dir + '/').indexOf(window.workingDir + '/') === 0 ? dir.substring(window.workingDir.length + 1) : dir, recent: true };
  });
  showQuick(recent.slice(0, query ? 5 : 12), query ? 'Searching…' : recent.length ? '' : 'Type a part of the name.');
  if (!query) return;
  quickTimer = setTimeout(function()
  {
    askSearch(query, 'name', false, function(answer)
    {
      if (input.value.trim() !== answer.q) return;
      const known = recent.slice(0, 5).map(function(h) { return h.path; });
      showQuick(recent.slice(0, 5).concat(answer.hits.filter(function(h) { return !h.directory && known.indexOf(h.path) < 0; })), answer.hits.length ? '' : 'Nothing found.');
    });
  }, 180);
}

function showQuick(hits, note)
{
  const list = document.getElementById('quick-list');
  quickHits = hits;
  quickAt = 0;
  list.textContent = '';
  hits.forEach(function(h, i)
  {
    const row = document.createElement('div');
    row.className = 'quick-row' + (i === 0 ? ' active' : '');
    row.setAttribute('role', 'option');
    row.appendChild(document.createTextNode((h.recent ? '🕘 ' : '📄 ') + h.name));
    const small = document.createElement('small');
    small.textContent = h.folder;
    row.appendChild(small);
    row.onclick = function() { pickQuick(i); };
    list.appendChild(row);
  });
  document.getElementById('quick-note').textContent = note;
}

function pickQuick(i)
{
  const h = quickHits[i];
  if (!h) return;
  document.getElementById('quick-open').close();
  openHit(h, { q: '' });
}

document.addEventListener('DOMContentLoaded', function()
{
  const input = document.getElementById('quick-text');
  if (!input) return;
  input.addEventListener('input', quickSearch);
  input.addEventListener('keydown', function(e)
  {
    if (e.key === 'ArrowDown' || e.key === 'ArrowUp')
    {
      if (!quickHits.length) return;
      quickAt = (quickAt + (e.key === 'ArrowDown' ? 1 : quickHits.length - 1)) % quickHits.length;
      document.querySelectorAll('#quick-list .quick-row').forEach(function(row, i)
      {
        row.classList.toggle('active', i === quickAt);
        if (i === quickAt) row.scrollIntoView({ block: 'nearest' });
      });
    }
    else if (e.key === 'Enter') pickQuick(quickAt);
    else return;
    e.preventDefault();
  });
});

// ----- Files from and to this device -----
let uploadTarget = null;

// folder: where the chosen files go; without it the working directory
function chooseUpload(folder)
{
  uploadTarget = folder || window.workingDir;
  if (!uploadTarget)
  {
    showNotification('Open a project folder first: double-click it in the explorer.');
    return;
  }
  const input = document.getElementById('upload-files');
  input.value = '';
  input.click();
}

// files: [{ file, name }], the name with the folders it lies in. One after the other, each with its progress
function uploadFiles(folder, files)
{
  if (!files.length) return;
  const label = files.length === 1 ? files[0].name : files.length + ' files';
  let text = 'Uploading ' + label + '…';
  treeBusyOps.push(text);
  updateTreeBusy();
  const say = function(next)
  {
    treeBusyOps[treeBusyOps.indexOf(text)] = next;
    text = next;
    updateTreeBusy();
  };
  const existing = [], failed = [];
  let done = 0, i = 0;
  const finish = function()
  {
    treeBusyOps.splice(treeBusyOps.indexOf(text), 1);
    updateTreeBusy();
    treeOpDone([folder], true);
    if (done) showNotification('Uploaded ' + (done === 1 ? '1 file' : done + ' files') + ' to ' + treeFolderName(folder) + '.');
    if (failed.length) showNotification('Not uploaded: ' + failed.join('; '), 12000);
    if (existing.length) showConfirm((existing.length === 1 ? '"' + existing[0].name + '" is' : existing.length + ' files are') + ' there already (' + existing.slice(0, 5).map(function(f) { return f.name; }).join(', ') + (existing.length > 5 ? ', …' : '') + '). Replace?', function()
    {
      uploadFiles(folder, existing.map(function(f) { return { file: f.file, name: f.name, replace: true }; }));
    }, 'Replace');
  };
  const next = function()
  {
    if (i >= files.length) return finish();
    const f = files[i++];
    const xhr = new XMLHttpRequest();
    xhr.open('POST', '/upload/' + encodePath(folder) + '?ajaxcall=1&name=' + encodeURIComponent(f.name) + (f.replace ? '&replace=1' : ''), true);
    xhr.setRequestHeader('Content-Type', 'application/octet-stream');
    xhr.upload.onprogress = function(e) { if (e.lengthComputable) say('Uploading ' + (files.length > 1 ? i + ' of ' + files.length + ': ' : '') + f.name + ' ' + Math.round(e.loaded / e.total * 100) + '%'); };
    xhr.onloadend = function()
    {
      const part = function(name)
      {
        const el = xhr.status === 200 && xhr.responseXML ? xhr.responseXML.getElementsByTagName(name)[0] : null;
        return el ? el.textContent.trim() : '';
      };
      if (part('result') === 'ok') done++;
      else if (part('result') === 'exists') existing.push(f);
      else failed.push(f.name + ' (' + (part('reason') || (xhr.status === 413 ? 'too large for the server in between' : 'the server did not take it')) + ')');
      next();
    };
    xhr.send(f.file);
  };
  next();
}

function downloadPath(path)
{
  const a = document.createElement('a');
  a.href = '/download/' + encodePath(path);
  a.download = '';
  document.body.appendChild(a);
  a.click();
  a.remove();
}

// Several files come as one zip
function downloadTicked()
{
  const paths = tickedPaths();
  if (!paths.length) return;
  if (paths.length === 1) return downloadPath(paths[0]);
  const form = document.createElement('form');
  form.method = 'post';
  form.action = '/download';
  const input = document.createElement('input');
  input.type = 'hidden';
  input.name = 'paths';
  input.value = JSON.stringify(paths);
  form.appendChild(input);
  document.body.appendChild(form);
  form.submit();
  form.remove();
}

// Files and folders dropped onto the explorer: into the folder under the pointer, else into the working directory
function droppedFiles(items, done)
{
  const out = [];
  let open = 0;
  const end = function() { if (--open === 0) done(out); };
  const walk = function(entry, base)
  {
    open++;
    if (entry.isFile) entry.file(function(file) { out.push({ file: file, name: base + entry.name }); end(); }, end);
    else
    {
      const reader = entry.createReader();
      const more = function()
      {
        reader.readEntries(function(list)
        {
          if (!list.length) return end();
          list.forEach(function(e) { if (e.name.charAt(0) !== '.') walk(e, base + entry.name + '/'); });
          more();
        }, end);
      };
      more();
    }
  };
  open++;
  Array.from(items).forEach(function(item)
  {
    const entry = item.webkitGetAsEntry ? item.webkitGetAsEntry() : null;
    if (entry) walk(entry, '');
  });
  end();
}

document.addEventListener('DOMContentLoaded', function()
{
  const picker = document.getElementById('upload-files');
  const pane = document.getElementById('pane-files');
  if (!picker || !pane) return;
  picker.addEventListener('change', function()
  {
    if (picker.files.length) uploadFiles(uploadTarget, Array.from(picker.files).map(function(f) { return { file: f, name: f.name }; }));
  });
  let over = null;
  const mark = function(li)
  {
    if (over === li) return;
    if (over) over.classList.remove('drop-target');
    over = li;
    if (over) over.classList.add('drop-target');
  };
  const folderAt = function(target)
  {
    let li = target.closest ? target.closest('#menu li') : null;
    if (li && li.dataset.type == 3) li = li.parentElement ? li.parentElement.previousElementSibling : null;
    return li && li.dataset.type == 2 ? li : window.workingDir ? treeFolderLi(window.workingDir) : null;
  };
  pane.addEventListener('dragover', function(e)
  {
    if (!e.dataTransfer || Array.from(e.dataTransfer.types).indexOf('Files') < 0) return;
    e.preventDefault();
    mark(folderAt(e.target));
    pane.classList.add('dropping');
  });
  pane.addEventListener('dragleave', function(e)
  {
    if (pane.contains(e.relatedTarget)) return;
    mark(null);
    pane.classList.remove('dropping');
  });
  pane.addEventListener('drop', function(e)
  {
    if (!e.dataTransfer || !e.dataTransfer.items) return;
    e.preventDefault();
    const li = folderAt(e.target);
    const folder = li ? treeFolderKey(li) : window.workingDir;
    mark(null);
    pane.classList.remove('dropping');
    if (!folder) showNotification('Open a project folder first: double-click it in the explorer.');
    else droppedFiles(e.dataTransfer.items, function(files) { uploadFiles(folder, files); });
  });
  // A file dropped beside the explorer would otherwise replace the page
  ['dragover', 'drop'].forEach(function(type)
  {
    window.addEventListener(type, function(e) { if (!e.defaultPrevented && e.dataTransfer && Array.from(e.dataTransfer.types).indexOf('Files') >= 0) e.preventDefault(); });
  });
});

function copyPubkey()
{
  var el = document.getElementById('aether-pubkey');
  if (!el) return;
  el.select();
  if (navigator.clipboard && navigator.clipboard.writeText) navigator.clipboard.writeText(el.value);
  else document.execCommand('copy');
  showNotification('Public key copied to clipboard');
}

function downloadPubkey()
{
  var el = document.getElementById('aether-pubkey');
  if (!el) return;
  var blob = new Blob([el.value + '\n'], { type: 'text/plain' });
  var a = document.createElement('a');
  a.href = URL.createObjectURL(blob);
  a.download = 'aether.pub';
  document.body.appendChild(a);
  a.click();
  document.body.removeChild(a);
  URL.revokeObjectURL(a.href);
}

let lastClickTime = 0;
let lastClickRow = null;

// ===== The open text document =====
// The text in the editor belongs to exactly one file, openDoc, and that is null until the file's text has arrived:
// nothing is ever saved for a file that was not read first. A save sends only what changed, so the rest of the file
// stays byte for byte (line ends, encoding, spacing), and says which version it is based on, so that a change made
// elsewhere is noticed instead of overwritten. Text that is not stored yet is also kept in this browser.
let saveTimeout = null;
const AUTO_SAVE_DELAY = 2000; // 2 seconds
const SAVE_RETRY_DELAYS = [3000, 6000, 15000, 30000];
const NEWS_INTERVAL = 30000;
const NEWS_IDLE_LIMIT = 30 * 60 * 1000;
// { url, version, charset, raw, base, eol, saving, waiters, failures, halted, theirs }
//   raw: the text as the storage has it; base: the same as the editor gives it, every line end a \n
//   halted: 'conflict', 'gone' or 'encoding': the user decides before anything is saved again
let openDoc = null;
let openTurn = 0;       // counts files being opened: the answer for one the user has left again is ignored
let arrivedDoc = null;
let docQuiet = 0;       // above 0 while the program itself changes the text
let draftTimer = null;
let lastUserInput = Date.now();
let lastTyped = 0;      // when the user last changed the open text
let calmTurn = -1;      // the openTurn of a file the AI has brought up: it does not take the keyboard

function isTyping()
{
  return !!openDoc && Date.now() - lastTyped < 15000;
}

// FNV-1a 32-bit; must stay identical to fnv1a() in SaveBean.java
function fnv1aHash(str)
{
  var hash = 0x811c9dc5;
  for (var i = 0; i < str.length; i++)
  {
    hash ^= str.charCodeAt(i);
    hash = Math.imul(hash, 0x01000193);
  }
  return hash >>> 0;
}

// Single contiguous changed region between two strings (common prefix/suffix scan)
function computeSplice(oldStr, newStr)
{
  var oldLen = oldStr.length, newLen = newStr.length;
  var minLen = Math.min(oldLen, newLen);
  var start = 0;
  while (start < minLen && oldStr.charCodeAt(start) === newStr.charCodeAt(start)) start++;
  // Never through the middle of an emoji: half a character cannot be sent
  if (start > 0 && (oldStr.charCodeAt(start - 1) & 0xfc00) === 0xd800) start--;
  var suffix = 0;
  while (suffix < minLen - start && oldStr.charCodeAt(oldLen - 1 - suffix) === newStr.charCodeAt(newLen - 1 - suffix)) suffix++;
  if (suffix > 0 && (oldStr.charCodeAt(oldLen - suffix) & 0xfc00) === 0xdc00) suffix--;
  return { start: start, deleteCount: oldLen - start - suffix, text: newStr.substring(start, newLen - suffix) };
}

function setSaveStatus(status) {
  const el = document.getElementById('save-status');
  if (el) {
    if (status === 'saved') el.textContent = '(saved)';
    else if (status === 'unsaved') el.textContent = '(unsaved)';
    else if (status === 'saving') el.textContent = '(saving...)';
    else if (status === 'failed') el.textContent = '(not saved yet)';
    else el.textContent = '';
    el.classList.toggle('attention', status === 'failed');
  }
}

function setFileName(name, loading)
{
  const el = document.getElementById('current-filename');
  if (el)
  {
    el.textContent = name || 'No file open';
    el.classList.toggle('loading', !!loading);
  }
  const count = /^\(\d+\) /.exec(document.title);
  document.title = (count ? count[0] : '') + (name ? name + ' – aether.ing' : 'aether.ing');
}

function unixLineEnds(text)
{
  return text.indexOf('\r') < 0 ? text : text.replace(/\r\n?/g, '\n');
}

// The line end most lines of a stored text have; raw is that text and base the editor's form of it
function usualLineEnd(raw, base)
{
  return (raw.match(/\r\n/g) || []).length > (base.split('\n').length - 1) / 2 ? '\r\n' : '\n';
}

// Where a position of the editor's text lies in the text as it is stored
function storedIndex(raw, index)
{
  let at = 0;
  for (let i = 0; i < index; i++) at += raw.charCodeAt(at) === 13 && raw.charCodeAt(at + 1) === 10 ? 2 : 1;
  return at;
}

// The changed part of the stored text: { from, count, put, raw }, raw being the whole text afterwards
function storedChange(doc, text)
{
  const s = computeSplice(doc.base, text);
  const plain = doc.raw === doc.base;
  const from = plain ? s.start : storedIndex(doc.raw, s.start);
  const to = plain ? s.start + s.deleteCount : storedIndex(doc.raw, s.start + s.deleteCount);
  const put = doc.eol === '\n' ? s.text : s.text.replace(/\n/g, doc.eol);
  return { from: from, count: to - from, put: put, raw: doc.raw.substring(0, from) + put + doc.raw.substring(to) };
}

// The user's text: while an AI edit is shown for review the editor holds old and new side by side
function documentText()
{
  return wholeCharacters(pendingEditReview ? pendingEditReview.original : editor.getValue());
}

// Half an emoji cannot be sent nor stored: the sign for an unknown character takes its place, as it is shown
function wholeCharacters(text)
{
  if (text.isWellFormed && text.isWellFormed()) return text;
  return text.replace(/[\ud800-\udbff][\udc00-\udfff]|[\ud800-\udfff]/g, function(c) { return c.length === 2 ? c : '\ufffd'; });
}

function documentChanged()
{
  return !!(openDoc && editor && documentText() !== openDoc.base);
}

function quietly(work)
{
  docQuiet++;
  try { work(); } finally { docQuiet--; }
}

// Changes the text only where it differs: cursor, scroll position and undo history stay
function setEditorText(text, origin)
{
  const s = computeSplice(editor.getValue(), text);
  if (!s.deleteCount && !s.text) return;
  quietly(function() { editor.replaceRange(s.text, editor.posFromIndex(s.start), editor.posFromIndex(s.start + s.deleteCount), origin); });
}

// ----- The bar above the text, for what the user has to know or decide -----
function showDocBar(text, buttons)
{
  const bar = document.getElementById('doc-bar');
  if (!bar) return;
  bar.textContent = '';
  const label = document.createElement('span');
  label.className = 'doc-bar-text';
  label.textContent = text;
  bar.appendChild(label);
  (buttons || []).forEach(function(b)
  {
    const button = document.createElement('button');
    button.type = 'button';
    button.className = 'p-btn' + (b.main ? ' review-approve' : '');
    button.textContent = b.label;
    if (b.title) button.title = b.title;
    button.onclick = b.run;
    bar.appendChild(button);
  });
  bar.classList.remove('hidden');
}

function hideDocBar()
{
  const bar = document.getElementById('doc-bar');
  if (bar) bar.classList.add('hidden');
}

// ----- Opening -----
// read.jsp hands the text over here; fetchDocument, which asked for it, knows what to do with it
function documentArrived(info)
{
  arrivedDoc = info;
}

// known: the version the editor has, to ask only whether there is a newer one
function fetchDocument(url, known, done)
{
  makeRequest('read/' + encodePath(url), known ? 'known=' + encodeURIComponent(known) : '', false, function(req)
  {
    const info = arrivedDoc;
    arrivedDoc = null;
    done(info || { state: req.status === 200 && req.responseXML ? 'login' : 'offline' });
  });
}

// Every way of opening a file ends here. after(loaded) runs when its text is in the editor, or could not be brought
function openFile(url, name, after)
{
  flushImageSave();
  leaveDocument();
  const turn = ++openTurn;
  currentFileUrl = url;
  window.openedFile = url;
  hideDocBar();
  closeFindBar();
  setSaveStatus('');
  setFileName(name || pathName(url), true);
  updateActionButtons();
  rememberFile(url);
  document.querySelectorAll('.file-item.opened').forEach(function(item) { item.classList.remove('opened'); });
  treeRowsOf([url]).forEach(function(item) { item.classList.add('opened'); });
  showView(viewForFile(url));
  blankEditor();
  showAddress();
  loadDocument(url, turn, after);
}

function loadDocument(url, turn, after)
{
  const left = leftDocs[url];
  if (left)
  {
    if (!leftWaiting[url]) leftWaiting[url] = [];
    leftWaiting[url].push(function() { if (turn === openTurn) loadDocument(url, turn, after); });
    setTimeout(function()
    {
      if (leftDocs[url] !== left || turn !== openTurn) return;
      left.givenUp = left.version || '-';
      leftSettled(left);
    }, leftWaitLimit);
    return;
  }
  fetchDocument(url, null, function(info)
  {
    // Pictures, clips and models: read.jsp has started their viewer, unless their storage did not answer
    if (turn !== openTurn || (isViewerFile(url) && info.state !== 'failed')) return;
    if (isViewerFile(url)) showView('editor');
    placeDocument(url, info);
    if (typeof after === 'function') after(!!openDoc);
  });
}

// The address names the project and the file, so a reload or a link comes back to both
function showAddress()
{
  if (!history) return;
  let address = window.workingDir ? 'tree/' + encodePath(window.workingDir) : '';
  if (currentFileUrl) address += (address ? '/' : '') + 'read/' + encodePath(currentFileUrl);
  history.replaceState({ url: address, data: '' }, '', '/' + address);
}

function blankEditor()
{
  if (!editor) return;
  quietly(function() { editor.setValue(''); });
  editor.clearHistory();
  editor.setOption('readOnly', true);
}

function placeDocument(url, info)
{
  const name = info.name || pathName(url);
  setFileName(name, false);
  if (info.state === 'login') return;
  // Gone, but text of this user was never saved: that is shown, with the question what to do
  const orphan = info.state === 'gone' ? readDraft(url) : null;
  if (orphan) info = { state: 'text', text: '', version: null, charset: orphan.charset };
  if (info.state !== 'text')
  {
    const again = { label: 'Try again', main: true, run: function() { openFile(url, name); } };
    const close = { label: 'Close', run: closeDocument };
    const fetch = { label: 'Download', main: true, run: function() { downloadPath(url); } };
    if (info.state === 'gone') showDocBar('There is no "' + name + '" here any more. It may have been renamed, moved or deleted.', [close]);
    else if (info.state === 'binary') showDocBar('"' + name + '" is not a text file.', [fetch, close]);
    else if (info.state === 'large') showDocBar('"' + name + '" is ' + Math.round(info.size / 1048576) + ' MB: too large for the editor.', [fetch, close]);
    else showDocBar('"' + name + '" could not be opened' + (info.reason ? ': ' + info.reason : ', the server did not answer.'), [again, close]);
    return;
  }
  initEditor();
  if (!editor) return;
  openDoc = { url: url, version: info.version, charset: info.charset, raw: info.text, base: unixLineEnds(info.text), eol: '\n', saving: false, waiters: [], failures: 0, halted: null };
  openDoc.eol = usualLineEnd(openDoc.raw, openDoc.base);
  setEditorLanguage(name);
  quietly(function() { editor.setValue(openDoc.base); });
  // Each file has a history of its own: undo must never bring another file's text back
  editor.clearHistory();
  editor.setOption('readOnly', false);
  editor.setCursor(0, 0);
  editorDocUrl = url;
  setSaveStatus('');
  if (orphan)
  {
    setEditorText(unixLineEnds(orphan.raw), '+draft');
    documentGone();
    takeDraft(orphan);
  }
  else restoreDraft(info);
  // Every load ends here, a reload of the page too: a document opens the way the last one was looked at
  const inViewer = isMarkdownFile(url) && markdownViewPreferred();
  const calm = calmTurn === openTurn;
  if (inViewer) showView('markdown');
  setTimeout(function()
  {
    editor.refresh();
    if (!inViewer && !calm) editor.focus();
  }, 10);
}

// Files the user has left while their last change was still on its way. One of them is opened again only when that is
// settled: read too early it would show the text of before, and the draft would look like somebody else's
let leftDocs = {};
let leftWaiting = {};
// A save that takes longer than this is not waited for: the file opens with the text of its draft
let leftWaitLimit = 10000;

function leftSettled(doc)
{
  if (leftDocs[doc.url] !== doc) return;
  delete leftDocs[doc.url];
  const waiting = leftWaiting[doc.url] || [];
  delete leftWaiting[doc.url];
  waiting.forEach(function(go) { go(); });
}

function storeLeft(doc, text, kept)
{
  if (doc.givenUp)
  {
    // Opened again before this save ended. If it was stored after all, that is what the open text is based on now
    if (openDoc && openDoc.url === doc.url && openDoc.version === doc.givenUp && doc.version !== doc.givenUp) baseOn(openDoc, { text: doc.raw, version: doc.version, charset: doc.charset });
    return;
  }
  leftDocs[doc.url] = doc;
  if (doc.saving)
  {
    doc.waiters.push(function() { storeLeft(doc, text, kept); });
    return;
  }
  if (text === doc.base)
  {
    dropDraft(doc.url);
    return leftSettled(doc);
  }
  const change = storedChange(doc, text);
  sendDocument(doc, change, false, function(answer)
  {
    if (answer.result === 'ok')
    {
      doc.version = answer.version;
      doc.raw = change.raw;
      doc.base = text;
    }
    if (doc.givenUp) return storeLeft(doc, text, kept);
    if (answer.result === 'ok') dropDraft(doc.url);
    else if (!kept) showNotification('The last change to ' + pathName(doc.url) + ' could not be saved.', 15000);
    else if (answer.result !== 'login') setTimeout(storeDrafts, 5000);
    leftSettled(doc);
  });
}

// Before another file takes the editor: what is not stored yet is kept here and stored in the background
function leaveDocument()
{
  if (pendingEditReview)
  {
    // The AI waits for an answer: the question moves into the chat
    const data = pendingEditReview.data;
    resolveEditReview(false, true);
    showChatPatchApproval(data);
  }
  if (saveTimeout) clearTimeout(saveTimeout);
  saveTimeout = null;
  const doc = openDoc;
  if (doc && documentChanged())
  {
    const text = documentText();
    const kept = keepDraft();
    if (!doc.halted) storeLeft(doc, text, kept);
  }
  else if (doc && doc.saving) storeLeft(doc, doc.savingText, true);
  openDoc = null;
  editorDocUrl = null;
}

// Puts the file away; the pane shows its start page
function closeDocument()
{
  leaveDocument();
  openTurn++;
  currentFileUrl = null;
  window.openedFile = null;
  hideDocBar();
  setSaveStatus('');
  setFileName(null);
  blankEditor();
  updateActionButtons();
  document.querySelectorAll('.file-item.opened').forEach(function(item) { item.classList.remove('opened'); });
  showAddress();
  showView('browser');
}

// ----- Saving -----
function saveBody(doc, change, whole, force)
{
  let data = 'client=' + aiClientId + '&charset=' + encodeURIComponent(doc.charset) + '&baselen=' + doc.raw.length + '&basehash=' + fnv1aHash(doc.raw);
  if (force) data += '&force=1';
  else if (doc.version) data += '&version=' + encodeURIComponent(doc.version);
  if (whole || force) return data + '&content=' + encodeURIComponent(change.raw);
  return data + '&patchstart=' + change.from + '&patchdelete=' + change.count + '&content=' + encodeURIComponent(change.put);
}

// done({ result, version, reason }): what SaveBean answered, or 'login' / 'offline' when the save never reached it
function sendDocument(doc, change, force, done, whole)
{
  const url = doc.url;
  makeRequest('save/' + encodePath(url), saveBody(doc, change, whole, force), false, function(req)
  {
    const xml = req.status === 200 ? req.responseXML : null;
    const part = function(name)
    {
      const el = xml ? xml.getElementsByTagName(name)[0] : null;
      return el ? el.textContent.trim() : '';
    };
    const answer = { result: part('result') || (xml ? 'login' : 'offline'), version: part('version'), reason: part('reason') };
    // The server has another text to apply the change to: once more with all of it
    if (answer.result === 'resync' && !whole) sendDocument(doc, change, force, done, true);
    // Renamed or moved on the way: it is not gone, only no longer there
    else if (answer.result === 'gone' && doc.url !== url) sendDocument(doc, change, force, done, whole);
    else done(answer);
  });
}

// Stores the open document if it changed. done(stored) also runs when that has to wait; the text is safe in the draft then
function autoSave(done)
{
  const finish = typeof done === 'function' ? done : function() {};
  const doc = openDoc;
  if (saveTimeout) clearTimeout(saveTimeout);
  saveTimeout = null;
  if (!doc || !editor || isViewerFile(currentFileUrl)) return finish(true);
  if (doc.saving)
  {
    doc.waiters.push(finish);
    return;
  }
  const text = documentText();
  if (text === doc.base)
  {
    dropDraft(doc.url);
    if (!doc.halted) setSaveStatus('saved');
    return finish(true);
  }
  if (doc.halted)
  {
    keepDraft();
    return finish(false);
  }
  const change = storedChange(doc, text);
  doc.saving = true;
  doc.savingText = text;
  setSaveStatus('saving');
  sendDocument(doc, change, false, function(answer) { documentSaved(doc, change, text, answer, finish); });
}

function documentSaved(doc, change, text, answer, finish)
{
  doc.saving = false;
  const waiters = doc.waiters.splice(0);
  const stored = answer.result === 'ok';
  if (stored)
  {
    doc.version = answer.version;
    doc.raw = change.raw;
    doc.base = text;
    if (doc.failures) showNotification('The connection is back: ' + pathName(doc.url) + ' is saved.');
    doc.failures = 0;
  }
  if (openDoc === doc)
  {
    if (stored)
    {
      if (documentChanged()) scheduleSave(AUTO_SAVE_DELAY);
      else
      {
        setSaveStatus('saved');
        dropDraft(doc.url);
      }
    }
    else
    {
      const kept = keepDraft();
      setSaveStatus('failed');
      if (answer.result === 'conflict') lookForNews(true);
      else if (answer.result === 'gone') documentGone();
      else if (answer.result === 'encoding')
      {
        doc.halted = 'encoding';
        showDocBar(answer.reason + '. Remove it, or store the whole file as UTF-8.', [{ label: 'Store as UTF-8', main: true, run: function() { doc.charset = 'UTF-8'; doc.halted = null; hideDocBar(); autoSave(); } }]);
      }
      else if (answer.result !== 'login')
      {
        if (!doc.failures) showNotification((answer.result === 'offline' ? 'No connection to the server.' : 'Not saved: ' + (answer.reason || answer.result) + '.') + (kept ? ' Your text is kept in this browser and saved as soon as it works again.' : ' Keep this page open: it is tried again.'), 10000);
        scheduleSave(SAVE_RETRY_DELAYS[Math.min(doc.failures, SAVE_RETRY_DELAYS.length - 1)]);
        doc.failures++;
      }
    }
  }
  finish(stored);
  if (!waiters.length) return;
  if (openDoc === doc) autoSave(function(ok) { waiters.forEach(function(w) { w(ok); }); });
  else waiters.forEach(function(w) { w(stored); }); // left meanwhile (storeLeft)
}

function scheduleSave(delay)
{
  if (saveTimeout) clearTimeout(saveTimeout);
  saveTimeout = setTimeout(autoSave, delay);
}

// The editor's change event
function triggerAutoSave()
{
  if (docQuiet || !openDoc || isViewerFile(currentFileUrl)) return;
  lastTyped = Date.now();
  if (openDoc.halted === 'encoding')
  {
    openDoc.halted = null;
    hideDocBar();
  }
  if (!draftTimer) draftTimer = setTimeout(keepDraft, openDoc.base.length > 500000 ? 2000 : 400);
  if (openDoc.halted) return;
  if (!openDoc.failures) setSaveStatus('unsaved');
  scheduleSave(AUTO_SAVE_DELAY);
}

// ----- Changes made elsewhere: another device, the AI, a program on the server -----
function lookForNews(conflict)
{
  const doc = openDoc;
  if (!doc || doc.looking || doc.saving || pendingEditReview || (doc.halted && doc.halted !== 'encoding')) return;
  const asked = doc.version;
  doc.looking = true;
  fetchDocument(doc.url, asked || '-', function(info)
  {
    doc.looking = false;
    if (openDoc !== doc || pendingEditReview) return;
    if (doc.saving || doc.version !== asked) return;
    if (info.state === 'text') takeNews(info);
    else if (info.state === 'gone') documentGone();
    // The save was refused, yet nothing is newer: what was in the way (an AI edit being written) is about to land
    else if (conflict === true) scheduleSave(3000);
  });
}

function baseOn(doc, info)
{
  doc.raw = info.text;
  doc.base = unixLineEnds(info.text);
  // A file that was empty or of one line has none to go by: it keeps what it had
  if (doc.base.indexOf('\n') >= 0) doc.eol = usualLineEnd(doc.raw, doc.base);
  doc.version = info.version;
  doc.charset = info.charset;
  doc.failures = 0;
}

function takeNews(info)
{
  const doc = openDoc;
  const theirs = unixLineEnds(info.text);
  const mine = documentText();
  if (mine === doc.base || mine === theirs)
  {
    setEditorText(theirs, '+news');
    baseOn(doc, info);
    dropDraft(doc.url);
    setSaveStatus('saved');
    return;
  }
  const a = computeSplice(doc.base, mine);
  const b = computeSplice(doc.base, theirs);
  const between = a.start < b.start ? doc.base.substring(a.start + a.deleteCount, b.start) : doc.base.substring(b.start + b.deleteCount, a.start);
  const apart = a.start < b.start ? a.start + a.deleteCount < b.start : b.start + b.deleteCount < a.start;
  // On different lines both changes can stay
  if (apart && between.indexOf('\n') >= 0)
  {
    const at = b.start < a.start ? b.start : b.start + a.text.length - a.deleteCount;
    quietly(function() { editor.replaceRange(b.text, editor.posFromIndex(at), editor.posFromIndex(at + b.deleteCount), '+news'); });
    baseOn(doc, info);
    showNotification(pathName(doc.url) + ' was changed elsewhere too. Both changes are in the text now.', 6000);
    scheduleSave(200);
    return;
  }
  documentConflict(info, '"' + pathName(doc.url) + '" was changed elsewhere, in the same place as your text.');
}

function documentConflict(info, text)
{
  const doc = openDoc;
  doc.halted = 'conflict';
  setSaveStatus('failed');
  keepDraft();
  const settle = function(mine)
  {
    // The version not chosen stays within reach: undo brings it back
    const theirs = unixLineEnds(info.text);
    const own = documentText();
    setEditorText(theirs, '+theirs');
    if (mine) setEditorText(own, '+mine');
    baseOn(doc, info);
    doc.halted = null;
    hideDocBar();
    if (mine) autoSave();
    else
    {
      dropDraft(doc.url);
      setSaveStatus('saved');
    }
    showNotification('Undo (Ctrl+Z) brings the other version back.', 5000);
  };
  showDocBar(text + ' Which one counts?', [{ label: 'Keep mine', main: true, run: function() { settle(true); } }, { label: 'Use the other one', run: function() { settle(false); } }]);
}

function documentGone()
{
  const doc = openDoc;
  if (!doc) return;
  doc.halted = 'gone';
  const again = function()
  {
    const text = documentText();
    sendDocument(doc, storedChange(doc, text), true, function(answer)
    {
      if (answer.result !== 'ok')
      {
        showNotification('Not saved: ' + (answer.reason || 'the server did not answer') + '.', 8000);
        return;
      }
      doc.halted = null;
      hideDocBar();
      documentSaved(doc, storedChange(doc, text), text, answer, function() {});
      refreshTreeExplorer();
    });
  };
  showDocBar('"' + pathName(doc.url) + '" was deleted, renamed or moved elsewhere. Its text is still here.', [{ label: 'Save it again', main: true, run: again }, { label: 'Close', run: function() { dropDraft(doc.url); openDoc = null; closeDocument(); } }]);
}

// file_changed, file_moved and file_deleted from the server (FileNews): the open file and the project follow
function documentNews(news)
{
  const within = function(path, item) { return !!path && (path === item || path.indexOf(item + '/') === 0); };
  if (news.type === 'file_changed')
  {
    if (openDoc && news.path === openDoc.url && news.client !== aiClientId && news.version !== openDoc.version) setTimeout(lookForNews, 100);
    return;
  }
  if (news.type === 'file_moved')
  {
    if (within(window.workingDir, news.from)) window.workingDir = news.to + window.workingDir.substring(news.from.length);
    if (within(currentFileUrl, news.from))
    {
      const to = news.to + currentFileUrl.substring(news.from.length);
      if (!openDoc || isViewerFile(to) || isViewerFile(currentFileUrl)) openFile(to);
      else
      {
        dropDraft(openDoc.url);
        openDoc.before = (openDoc.before || []).concat(openDoc.url);
        currentFileUrl = window.openedFile = openDoc.url = editorDocUrl = to;
        setFileName(pathName(to), false);
        setEditorLanguage(pathName(to));
        if (documentChanged()) keepDraft();
        updateMarkdownTools(isMarkdownFile(to) && !document.getElementById('markdown-container').classList.contains('hidden') ? 'markdown' : 'editor');
      }
    }
    showAddress();
    return;
  }
  if (news.type !== 'file_deleted') return;
  // Asked for once is once: the same name may be a new file later
  const known = deletedHere.some(function(d) { return d.path === news.path && Date.now() - d.time < 300000; });
  deletedHere = deletedHere.filter(function(d) { return d.path !== news.path; });
  if (within(currentFileUrl, news.path))
  {
    // Deleted right here: the user knows. Anybody else's deletion is shown, the text stays until they decide
    if (known || !openDoc)
    {
      if (openDoc) dropDraft(openDoc.url, true);
      openDoc = null;
      closeDocument();
    }
    else documentGone();
  }
}

// What this page has asked the server to delete: { path, time }
let deletedHere = [];

function deletingHere(paths)
{
  deletedHere = deletedHere.concat(paths.map(function(path) { return { path: path, time: Date.now() }; }));
}

// ----- Text that is not stored yet, kept in this browser until it is -----
function draftPrefix()
{
  return 'aether.draft.' + window.aetherUser + ':';
}

// False when the text could not be kept (private window, full storage)
function keepDraft()
{
  if (draftTimer) clearTimeout(draftTimer);
  draftTimer = null;
  const doc = openDoc;
  if (!doc || !editor) return true;
  if (!documentChanged())
  {
    dropDraft(doc.url);
    return true;
  }
  if (!window.aetherUser) return false;
  const draft = { raw: storedChange(doc, documentText()).raw, version: doc.version, charset: doc.charset, baseLen: doc.raw.length, baseHash: fnv1aHash(doc.raw), conflict: doc.halted === 'conflict', time: Date.now() };
  try
  {
    localStorage.setItem(draftKey(doc.url), JSON.stringify(draft));
    return true;
  }
  catch (e) { return false; }
}

// Each tab keeps its own: two of them may have the same file open, and what one keeps here can be the only copy of its
// text. A name without the part behind the line end is from before December 2026
function draftKey(url)
{
  return draftPrefix() + url + '\n' + aiClientId;
}

function draftKeys()
{
  const out = [];
  try { for (let i = 0; i < localStorage.length; i++) if (localStorage.key(i).indexOf(draftPrefix()) === 0) out.push(localStorage.key(i)); } catch (e) {}
  return out;
}

function draftUrlOf(key)
{
  return key.substring(draftPrefix().length).split('\n')[0];
}

function draftAt(key)
{
  let draft = null;
  try { draft = JSON.parse(localStorage.getItem(key)); } catch (e) {}
  if (!draft || typeof draft.raw !== 'string') return null;
  draft.key = key;
  return draft;
}

function dropDraftAt(key)
{
  try { localStorage.removeItem(key); } catch (e) {}
}

// The text of this tab, or the latest one of another
function readDraft(url)
{
  const own = draftAt(draftKey(url));
  if (own) return own;
  return draftKeys().filter(function(key) { return draftUrlOf(key) === url; }).map(draftAt).filter(Boolean).sort(function(a, b) { return b.time - a.time; })[0] || null;
}

// Without all only that of this tab
function dropDraft(url, all)
{
  if (openDoc && openDoc.url === url && draftTimer)
  {
    clearTimeout(draftTimer);
    draftTimer = null;
  }
  if (all) draftKeys().forEach(function(key) { if (draftUrlOf(key) === url) dropDraftAt(key); });
  else dropDraftAt(draftKey(url));
}

function draftUrls()
{
  return draftKeys().map(draftUrlOf).filter(function(url, i, all) { return all.indexOf(url) === i; });
}

// The text kept by another tab is in this one now, which keeps it from here on
function takeDraft(draft)
{
  if (draft.key !== draftKey(openDoc.url) && keepDraft()) dropDraftAt(draft.key);
}

// The file has just been opened: text of the last time that never reached the storage comes back
function restoreDraft(info)
{
  const draft = readDraft(openDoc.url);
  if (!draft) return;
  // The same text, or one that did reach the storage although its answer did not come back, and was changed since
  if (draft.raw === info.text || (info.stored || []).indexOf(draft.raw.length + ':' + fnv1aHash(draft.raw)) >= 0)
  {
    dropDraftAt(draft.key);
    return;
  }
  setEditorText(unixLineEnds(draft.raw), '+draft');
  if (!draft.conflict && draft.baseLen === info.text.length && draft.baseHash === fnv1aHash(info.text))
  {
    showNotification('Your last changes, which were not saved yet, are back.', 6000);
    setSaveStatus('unsaved');
    scheduleSave(500);
  }
  else documentConflict(info, 'Your text of ' + new Date(draft.time).toLocaleString() + ' was never saved, and the file was changed since.');
  takeDraft(draft);
}

// Drafts of files that are not open (the page was closed, the connection dropped): stored now, unless the file changed
let storingDrafts = false;
let draftsReported = [];

function storeDrafts()
{
  if (storingDrafts || !window.aetherUser) return;
  const waiting = draftKeys().filter(function(key) { return draftUrlOf(key) !== currentFileUrl && !leftDocs[draftUrlOf(key)]; });
  storingDrafts = true;
  const next = function()
  {
    const key = waiting.shift();
    if (!key)
    {
      storingDrafts = false;
      return;
    }
    const url = draftUrlOf(key), draft = draftAt(key);
    // A moment ago: another tab is typing it and saves it itself
    if (!draft || draft.conflict || Date.now() - draft.time < 10000) return next();
    const body = 'draft=1&client=' + aiClientId + '&charset=' + encodeURIComponent(draft.charset) + '&baselen=' + draft.baseLen + '&basehash=' + draft.baseHash + (draft.version ? '&version=' + encodeURIComponent(draft.version) : '') + '&content=' + encodeURIComponent(draft.raw);
    fetch('/save/' + encodePath(url) + '?ajaxcall=1', { method: 'POST', headers: { 'Content-Type': 'application/x-www-form-urlencoded' }, body: body }).then(function(r) { return r.text(); }).then(function(xml)
    {
      const result = /<result>(\w+)<\/result>/.exec(xml);
      const now = draftAt(key);
      // The tab it belongs to has gone on typing: what it keeps now is another text
      if (now && now.time !== draft.time) return next();
      if (result && result[1] === 'stored') dropDraftAt(key);
      else if (result && result[1] === 'ok')
      {
        dropDraftAt(key);
        showNotification('Saved your last changes to ' + pathName(url) + '.', 5000);
      }
      else if (result && draftsReported.indexOf(url) < 0)
      {
        draftsReported.push(url);
        showNotification(pathName(url) + ' has text of yours that is not saved: the file was changed, moved or deleted since. Open it to decide.', 12000);
      }
      if (result) next();
      else storingDrafts = false;
    }).catch(function() { storingDrafts = false; });
  };
  next();
}

// The page is going away or into the background. True when nothing can be lost
function saveBeforeLeaving()
{
  if (!documentChanged()) return true;
  const doc = openDoc;
  const kept = keepDraft();
  if (doc.halted || doc.failures) return false;
  const body = saveBody(doc, storedChange(doc, documentText()), false, false);
  // What a browser still sends after the page is gone is limited to 64 KB
  if (body.length > 60000) return false;
  try
  {
    fetch('/save/' + encodePath(doc.url) + '?ajaxcall=1', { method: 'POST', keepalive: true, headers: { 'Content-Type': 'application/x-www-form-urlencoded' }, body: body }).catch(function() {});
  }
  catch (e) { return false; }
  return kept;
}

window.addEventListener('beforeunload', function(e)
{
  if (saveBeforeLeaving()) return;
  e.preventDefault();
  e.returnValue = '';
});

// A phone that switches apps may never come back to this page: save at once, not in two seconds
document.addEventListener('visibilitychange', function()
{
  if (document.hidden)
  {
    if (documentChanged())
    {
      keepDraft();
      autoSave();
    }
  }
  else lookForNews();
});
window.addEventListener('focus', function() { lookForNews(); });
window.addEventListener('online', saveWaiting);

// The connection is back
function saveWaiting()
{
  if (openDoc && openDoc.failures) autoSave();
  storeDrafts();
}

['keydown', 'pointerdown'].forEach(function(type)
{
  document.addEventListener(type, function()
  {
    const slept = Date.now() - lastUserInput > NEWS_IDLE_LIMIT;
    lastUserInput = Date.now();
    if (slept) lookForNews();
  }, true);
});
// Not while nobody is there: asking would keep the login of an abandoned page alive for ever
setInterval(function()
{
  if (!document.hidden && Date.now() - lastUserInput < NEWS_IDLE_LIMIT) lookForNews();
}, NEWS_INTERVAL);

// ----- Logging out -----
function logout()
{
  const leave = function()
  {
    draftUrls().forEach(function(url) { dropDraft(url, true); });
    wsOutbox = [];
    openDoc = null;
    clearSessionState();
    makeRequest('logout', '', false);
  };
  autoSave(function(stored)
  {
    const left = draftUrls();
    if (stored && !left.length) leave();
    else showConfirm('Not everything is saved: ' + (left.length ? left.map(pathName).join(', ') : pathName(currentFileUrl)) + '. Log out and lose those changes?', leave, 'Log out');
  });
}

function updateActionButtons() {
  const newFileBtn = document.getElementById('new-file-btn');
  const newFolderBtn = document.getElementById('new-folder-btn');
  const canCreate = window.workingDir || currentFileUrl;
  if (newFileBtn) newFileBtn.disabled = !canCreate;
  if (newFolderBtn) newFolderBtn.disabled = !canCreate;
}

function createNewFile() {
  showNewItemDialog('file');
}

function createNewFolder() {
  showNewItemDialog('folder');
}

// A name without an extension becomes a Markdown document, unless it is one that files have by tradition. A dot at the
// end keeps any name as it is
function newFileName(name)
{
  if (name.length > 1 && name.charAt(name.length - 1) === '.') return name.substring(0, name.length - 1);
  if (name.indexOf('.') >= 0 || /^(dockerfile|makefile|jenkinsfile|gemfile|rakefile|procfile|vagrantfile|caddyfile|license|licence|copying|notice|authors|contributors|codeowners|cname|readme|changelog|version)$/i.test(name)) return name;
  return name + '.md';
}

// parent: the folder to create in (from a folder's ⋮ menu); without it, beside the open file or in the working directory
function showNewItemDialog(type, parent) {
  const dialog = document.getElementById('new-item-dialog');
  const title = document.getElementById('dialog-title');
  const input = document.getElementById('new-item-name');
  const submit = document.getElementById('new-item-submit');
  if (!dialog || !input || !title) return;

  title.textContent = type === 'file' ? 'New File' : 'New Folder';
  if (submit) submit.textContent = 'Create';
  input.value = '';
  const hint = document.getElementById('new-item-hint');
  const tell = function()
  {
    const typed = input.value.trim();
    hint.textContent = type === 'file' && typed && newFileName(typed) !== typed ? 'Will be created as ' + newFileName(typed) : '';
  };
  input.addEventListener('input', tell);
  tell();
  dialog.showModal();
  setTimeout(() => input.focus(), 10);

  const onClose = () => {
    dialog.removeEventListener('close', onClose);
    input.removeEventListener('input', tell);
    hint.textContent = '';
    if (dialog.returnValue === 'create') {
      let name = input.value.trim();
      if (!name) return;
      
      if (type === 'file') name = newFileName(name);

      let parentUrl = window.workingDir;
      if (parent) parentUrl = parent;
      else if (currentFileUrl) {
        const lastSlash = currentFileUrl.lastIndexOf('/');
        if (lastSlash !== -1) parentUrl = currentFileUrl.substring(0, lastSlash);
      }
      
      if (!parentUrl) return;
      treeOperation('new/' + encodePath(parentUrl), 'name=' + encodeURIComponent(name) + '&type=' + type, 'Creating ' + name + '…', null, parentUrl);
    }
  };
  dialog.addEventListener('close', onClose);
}

// ===== In-app confirm/alert, replacing the native dialogs =====
// Native confirm()/alert() block the whole page, are unstyled and look foreign on mobile.
// These are asynchronous, so callers pass a callback instead of branching on a return value.

function showConfirm(message, onConfirm, okLabel, title)
{
  const dialog = document.getElementById('confirm-dialog');
  const msgEl = document.getElementById('confirm-message');
  const titleEl = document.getElementById('confirm-title');
  const okBtn = document.getElementById('confirm-ok');
  const cancelBtn = document.getElementById('confirm-cancel');
  // No dialog in the DOM (e.g. a partial page): fall back rather than silently doing nothing
  if (!dialog || !msgEl || !okBtn)
  {
    if (confirm(message) && onConfirm) onConfirm();
    return;
  }

  msgEl.textContent = message;
  if (titleEl) titleEl.textContent = title || 'Confirm';
  okBtn.textContent = okLabel || 'OK';
  if (cancelBtn) cancelBtn.classList.remove('hidden');

  const onClose = () => {
    dialog.removeEventListener('close', onClose);
    if (dialog.returnValue === 'ok' && onConfirm) onConfirm();
  };
  dialog.addEventListener('close', onClose);
  dialog.showModal();
}

function showAlert(message, title)
{
  const dialog = document.getElementById('confirm-dialog');
  const msgEl = document.getElementById('confirm-message');
  const titleEl = document.getElementById('confirm-title');
  const okBtn = document.getElementById('confirm-ok');
  const cancelBtn = document.getElementById('confirm-cancel');
  if (!dialog || !msgEl || !okBtn)
  {
    alert(message);
    return;
  }

  msgEl.textContent = message;
  if (titleEl) titleEl.textContent = title || 'Notice';
  okBtn.textContent = 'OK';
  // An alert has nothing to cancel
  if (cancelBtn) cancelBtn.classList.add('hidden');

  const onClose = () => {
    dialog.removeEventListener('close', onClose);
    if (cancelBtn) cancelBtn.classList.remove('hidden');
  };
  dialog.addEventListener('close', onClose);
  dialog.showModal();
}

// ===== File management kebab menu: rename / move / delete =====

function showItemMenu(event, kebabEl) {
  event.stopPropagation();
  closeItemMenu();
  const li = kebabEl.closest('li');
  if (!li) return;
  const itemPath = li.dataset.url;
  const itemName = li.getAttribute('title') || itemPath.substring(itemPath.lastIndexOf('/') + 1);

  const menu = document.createElement('div');
  menu.id = 'item-menu';
  menu.className = 'item-menu';

  // Replaces the old ✏️ pin: only pinnable directories can become the working directory
  if (li.dataset.pinnable === 'true') {
    const setWd = document.createElement('div');
    setWd.className = 'dropdown-item';
    setWd.textContent = 'Set Work Dir';
    setWd.onclick = function() { closeItemMenu(); selectWorkingDirectory(li); };
    menu.appendChild(setWd);
  }

  const entry = function(text, run)
  {
    const div = document.createElement('div');
    div.className = 'dropdown-item';
    div.textContent = text;
    div.onclick = function() { closeItemMenu(); run(); };
    menu.appendChild(div);
  };
  if (li.dataset.type == 2) entry('New File', function() { showNewItemDialog('file', treeFolderKey(li)); });

  if (li.dataset.type == 2) {
    const newFolder = document.createElement('div');
    newFolder.className = 'dropdown-item';
    newFolder.textContent = 'New Folder';
    newFolder.onclick = function() { closeItemMenu(); showNewItemDialog('folder', treeFolderKey(li)); };
    menu.appendChild(newFolder);
    if (window.cutItem) {
      const paste = document.createElement('div');
      paste.className = 'dropdown-item';
      paste.textContent = 'Paste here (' + window.cutItem.name + ')';
      paste.onclick = function() { closeItemMenu(); pasteMovedItem(treeFolderKey(li)); };
      menu.appendChild(paste);
    }
    entry('Upload Here', function() { chooseUpload(treeFolderKey(li)); });
  }
  entry(li.dataset.type == 2 ? 'Download (zip)' : 'Download', function() { downloadPath(li.dataset.type == 2 ? treeFolderKey(li) : itemPath); });

  if (imgUrl && currentFileUrl === imgUrl && li.dataset.type == 3 && isImageFile(itemName) && itemPath !== imgUrl) {
    const addLayer = document.createElement('div');
    addLayer.className = 'dropdown-item';
    addLayer.textContent = 'Add as Layer';
    addLayer.onclick = function() { closeItemMenu(); addLayerFromPath(itemPath, itemName); };
    menu.appendChild(addLayer);
  }

  const rename = document.createElement('div');
  rename.className = 'dropdown-item';
  rename.textContent = 'Rename';
  rename.onclick = function() { closeItemMenu(); showRenameDialog(itemPath, itemName); };
  menu.appendChild(rename);

  const move = document.createElement('div');
  move.className = 'dropdown-item';
  move.textContent = 'Move';
  move.onclick = function() { closeItemMenu(); startMoveItem(itemPath, itemName); };
  menu.appendChild(move);

  const del = document.createElement('div');
  del.className = 'dropdown-item';
  del.textContent = 'Delete';
  del.onclick = function() {
    closeItemMenu();
    askDelete(li);
  };
  menu.appendChild(del);
  menu.querySelectorAll('.dropdown-item').forEach(function(item) { usable(item); });

  document.body.appendChild(menu);
  menu.classList.add('show');
  // Keep the popup inside the viewport: rows near the bottom or right edge would otherwise
  // open a menu that is partly unreachable, which is most visible on a phone
  const rect = kebabEl.getBoundingClientRect();
  const menuRect = menu.getBoundingClientRect();
  let top = rect.bottom;
  let left = rect.left;
  if (top + menuRect.height > window.innerHeight) top = Math.max(0, rect.top - menuRect.height);
  if (left + menuRect.width > window.innerWidth) left = Math.max(0, window.innerWidth - menuRect.width - 8);
  menu.style.top = top + 'px';
  menu.style.left = left + 'px';
}

function askDelete(li)
{
  const itemPath = li.dataset.url;
  const itemName = li.getAttribute('title') || pathName(itemPath);
  showConfirm('Delete "' + itemName + '"?' + deletionNote(itemPath), function() { deletingHere([itemPath]); treeOperation('deleteitem/' + encodePath(itemPath), '', 'Deleting ' + itemName + '…', [li]); }, 'Delete');
}

function closeItemMenu() {
  const existing = document.getElementById('item-menu');
  if (existing) existing.remove();
}

// Capture phase: tree rows call stopPropagation() in treeItemClick, so a bubbling listener
// never sees a tap on another row and the menu could only be dismissed by picking an entry
document.addEventListener('click', function(e)
{
  if (e.target.closest && e.target.closest('#item-menu')) return;
  closeItemMenu();
}, true);

document.addEventListener('keydown', function(e)
{
  if (e.key === 'Escape') closeItemMenu();
});

function showRenameDialog(path, currentName) {
  const dialog = document.getElementById('new-item-dialog');
  const title = document.getElementById('dialog-title');
  const input = document.getElementById('new-item-name');
  const submit = document.getElementById('new-item-submit');
  if (!dialog || !input || !title) return;

  title.textContent = 'Rename';
  if (submit) submit.textContent = 'Rename';
  input.value = currentName;
  dialog.showModal();
  setTimeout(() => input.select(), 10);

  const onClose = () => {
    dialog.removeEventListener('close', onClose);
    if (dialog.returnValue === 'create') {
      const newName = input.value.trim();
      if (!newName || newName === currentName) return;
      treeOperation('rename/' + encodePath(path), 'newname=' + encodeURIComponent(newName), 'Renaming ' + currentName + '…', treeRowsOf([path]));
    }
  };
  dialog.addEventListener('close', onClose);
}

// Move via cut/paste (mobile-friendly: no drag-and-drop needed). Cut marks an item, then the user
// navigates to the destination folder (via the existing working-directory pin) and taps Paste.
window.cutItem = null;

// paths: several items moved together (the ticked files); path and name then describe the group
function startMoveItem(path, name, paths) {
  window.cutItem = { path: path, name: name, paths: paths || null };
  const chip = document.getElementById('move-chip');
  const chipText = document.getElementById('move-chip-text');
  if (chipText) chipText.textContent = 'Moving: ' + name;
  if (chip) chip.classList.remove('hidden');
  const pasteBtn = document.getElementById('paste-btn');
  if (pasteBtn) pasteBtn.classList.remove('hidden');
}

function cancelMoveItem() {
  window.cutItem = null;
  const chip = document.getElementById('move-chip');
  if (chip) chip.classList.add('hidden');
  const pasteBtn = document.getElementById('paste-btn');
  if (pasteBtn) pasteBtn.classList.add('hidden');
}

// folder: the destination from a folder's ⋮ menu; the header's paste button uses the working directory
function pasteMovedItem(folder) {
  const target = typeof folder === 'string' ? folder : window.workingDir;
  if (!window.cutItem || !target) return;
  const text = 'Moving ' + window.cutItem.name + ' to ' + treeFolderName(target) + '…';
  if (window.cutItem.paths) treeOperation('movefile/' + encodePath(window.cutItem.paths[0]), 'paths=' + encodeURIComponent(JSON.stringify(window.cutItem.paths)) + '&folder=' + encodeURIComponent(target), text, treeRowsOf(window.cutItem.paths), target);
  else treeOperation('movefile/' + encodePath(window.cutItem.path), 'destination=' + encodeURIComponent(target + '/' + window.cutItem.name), text, treeRowsOf([window.cutItem.path]), target);
  cancelMoveItem();
}

let currentFileUrl = null;

// Images open in the layer viewer instead of the text editor
const IMAGE_EXTENSIONS = ['png', 'jpg', 'jpeg', 'gif', 'webp', 'bmp', 'svg', 'avif', 'ico'];

function isImageFile(filename) {
  if (!filename) return false;
  const lastDot = filename.lastIndexOf('.');
  if (lastDot === -1) return false;
  return IMAGE_EXTENSIONS.includes(filename.substring(lastDot + 1).toLowerCase());
}

// Videos, audio and 3D models open in their own viewers, like images; none of them is ever treated as text
const VIDEO_EXTENSIONS = ['mp4', 'm4v', 'webm', 'mov'];
const MODEL_EXTENSIONS = ['glb'];
const AUDIO_EXTENSIONS = ['mp3', 'wav', 'ogg', 'oga', 'opus', 'm4a', 'aac', 'flac'];

function fileExtension(filename) {
  if (!filename) return '';
  const lastDot = filename.lastIndexOf('.');
  return lastDot === -1 ? '' : filename.substring(lastDot + 1).toLowerCase();
}

function isVideoFile(filename) {
  return VIDEO_EXTENSIONS.includes(fileExtension(filename));
}

function is3dFile(filename) {
  return MODEL_EXTENSIONS.includes(fileExtension(filename));
}

function isAudioFile(filename) {
  return AUDIO_EXTENSIONS.includes(fileExtension(filename));
}

function isViewerFile(filename) {
  return isImageFile(filename) || isVideoFile(filename) || is3dFile(filename) || isAudioFile(filename);
}

// Markdown stays a text file (autosave, AI edits, the editor all apply): the viewer only shows it another way
function isMarkdownFile(filename) {
  const ext = fileExtension(filename);
  return ext === 'md' || ext === 'markdown';
}

function viewForFile(filename) {
  if (isImageFile(filename)) return 'image';
  if (isVideoFile(filename)) return 'video';
  if (is3dFile(filename)) return 'model';
  if (isAudioFile(filename)) return 'audio';
  if (isMarkdownFile(filename) && markdownViewPreferred()) return 'markdown';
  return 'editor';
}

function isSupportedFile(filename) {
  if (!filename) return false;
  if (isViewerFile(filename)) return true;
  if (languageKey(filename)) return true;
  const lastDot = filename.lastIndexOf('.');
  // Whatever is not known to be something else may be text: the server looks into it and says so when it is not
  return lastDot === -1 || !BINARY_EXTENSIONS.has(filename.substring(lastDot + 1).toLowerCase());
}

const BINARY_EXTENSIONS = new Set(['zip', 'gz', 'tgz', 'bz2', 'xz', 'zst', '7z', 'rar', 'tar', 'jar', 'war', 'ear', 'class', 'exe', 'msi', 'dll', 'so', 'dylib', 'a', 'o', 'bin', 'iso', 'img', 'dmg', 'pkg', 'deb', 'rpm', 'apk', 'aab', 'ipa', 'pdf', 'doc', 'docx', 'xls', 'xlsx', 'ppt', 'pptx', 'odt', 'ods', 'odp', 'epub', 'mobi', 'ttf', 'otf', 'woff', 'woff2', 'eot', 'psd', 'ai', 'indd', 'sketch', 'fig', 'xcf', 'tif', 'tiff', 'heic', 'heif', 'raw', 'cr2', 'nef', 'arw', 'dng', 'mkv', 'avi', 'wmv', 'flv', 'mpg', 'mpeg', 'mts', 'm2ts', 'wma', 'aiff', 'mid', 'blend', 'fbx', 'stl', '3ds', 'max', 'gltf', 'usdz', 'db', 'sqlite', 'sqlite3', 'mdb', 'pyc', 'wasm', 'safetensors', 'gguf', 'onnx', 'pt', 'ckpt', 'npy', 'npz', 'parquet', 'keystore', 'jks', 'p12', 'pfx']);

function treeItemClick(event) {
  event.stopPropagation();
  const el = event.currentTarget;
  const url = el.dataset.url;
  const type = el.dataset.type;
  const now = Date.now();
  
  if (type == 1 || type == 2) { // Volume or Directory
    if (now - lastClickTime < 400 && lastClickRow === el) { // Double click detected
      // Prevent default double-tap behavior (like zoom) and word selection
      if (event.preventDefault) event.preventDefault();
      if (window.getSelection) window.getSelection().removeAllRanges();
      lastClickTime = 0;
      // Providers (type 1) are storage roots, not projects: only a directory can be the working directory
      if (type == 2) selectWorkingDirectory(el);
      return;
    }

    // The first click opens or closes at once; the second of a double click opens it again (selectWorkingDirectory)
    lastClickTime = now;
    lastClickRow = el;
    const content = el.nextElementSibling;
    if (content && (content.classList.contains('folder-content') || content.tagName == 'UL')) {
      if (el.classList.contains('collapsed')) reloadTreeFolder(el);
      else toggleFolder(el);
    }

  } else if (type == 3) { // File
    const name = el.getAttribute('title') || pathName(url);
    if (!isSupportedFile(name)) {
      showConfirm('"' + name + '" cannot be shown here. Download it?', function() { downloadPath(url); }, 'Download', 'Not a text file');
      return;
    }

    openFile(url, name);
  }
}

function selectWorkingDirectory(el) {
  // Guard for every entry point: a provider is a storage root, never a project working directory
  if (el.dataset.type == 1) return;
  const url = el.dataset.url;
  const itemId = el.dataset.id || url;
  
  // Remove selection from others
  document.querySelectorAll('.tree-folder.selected, .tree-provider.selected').forEach(item => {
    item.classList.remove('selected');
  });
  // Select this one
  el.classList.add('selected');
  window.workingDir = itemId; 
  updateActionButtons();
  renderStartPage();
  console.log("Working Directory selected:", url, "ID:", itemId);
  
  showAddress();

  const content = el.nextElementSibling;
  const callback = () => {
    // Refresh menu (AI pane) WITHOUT clobbering the tree explorer
    makeRequest('menu', 'noTree=1', false);
  };
  
  if (content && (content.classList.contains('folder-content') || content.tagName == 'UL')) {
    const tempId = content.id || 'tree-' + Math.random().toString(36).substr(2, 9);
    content.id = tempId;
    el.classList.add('loading');
    // Use targetId to make it surgical - only update THIS folder
    makeRequest('tree/' + encodePath(itemId), 'targetId=' + tempId + '&setWD=1', false, callback);
    if (el.classList.contains('collapsed')) toggleFolder(el);
  } else {
    makeRequest('tree/' + encodePath(itemId), 'setWD=1', false, callback);
  }
}

// ===== Characters (co-writer): the cast is extracted from AGENTS.md on the server and cached in aether.ing.json =====
function characterStorageKey()
{
  return 'aether.character.' + (window.workingDir || '');
}

function updateCharacterBar()
{
  const bar = document.getElementById('character-bar');
  if (!bar) return;
  const on = !!(currentAgent && currentAgent.characters);
  bar.classList.toggle('hidden', !on);
  if (on) syncCharacters(false);
}

// force re-reads AGENTS.md even when it did not change; otherwise the server only answers with the cached list
function syncCharacters(force)
{
  // Quiet on purpose: wsSend would queue it with an "offline" toast, and the socket open handler asks again
  if (!(ws && ws.readyState === 1)) return;
  const btn = document.getElementById('character-resync');
  if (force && btn)
  {
    btn.disabled = true;
    setTimeout(function() { btn.disabled = false; }, 120000);
  }
  ws.send(JSON.stringify({ type: 'characters_sync', force: !!force }));
}

function renderCharacters(data)
{
  const select = document.getElementById('character-select');
  if (!select) return;
  // An answer for another project (the user switched while it was running) must not fill this list
  if (data.workingDir && window.workingDir && data.workingDir !== window.workingDir) return;
  let wanted = select.value;
  if (!wanted) try { wanted = localStorage.getItem(characterStorageKey()) || ''; } catch (e) {}
  select.textContent = '';
  const narrator = document.createElement('option');
  narrator.value = '';
  narrator.textContent = 'Narrator';
  select.appendChild(narrator);
  (data.characters || []).forEach(function(c) {
    const opt = document.createElement('option');
    opt.value = c.name;
    opt.textContent = c.name;
    select.appendChild(opt);
  });
  select.value = wanted;
  if (select.value !== wanted) select.value = '';
  const btn = document.getElementById('character-resync');
  if (btn) btn.disabled = false;
}

function onCharacterChange()
{
  const select = document.getElementById('character-select');
  try { localStorage.setItem(characterStorageKey(), select ? select.value : ''); } catch (e) {}
}

// The pictures an image agent receives, numbered exactly as the server numbers them (ImageWorker.inputImages):
// ticked images in explorer order, with the open image first when it is not ticked
let imageOrderSignature = '';

function getInputImageFiles() {
  if (!(currentAgent && currentAgent.image)) return [];
  const files = getSelectedContextFiles().filter(isImageFile);
  if (currentFileUrl && isImageFile(currentFileUrl) && files.indexOf(currentFileUrl) < 0) files.unshift(currentFileUrl);
  return files;
}

// @-mentions in the chat input: typing @ offers the ticked files. For image agents these are the numbered input
// images; the server turns "@name" into "image N" before the prompt reaches the image model
let mentionItems = [];
let mentionIndex = 0;

function mentionCandidates() {
  const names = [];
  if (currentAgent && currentAgent.image) getInputImageFiles().forEach(function(f, i) { names.push({ name: f.substring(f.lastIndexOf('/') + 1), label: 'Image ' + (i + 1) }); });
  else
  {
    const files = getSelectedContextFiles();
    if (currentFileUrl && files.indexOf(currentFileUrl) < 0) files.unshift(currentFileUrl);
    files.forEach(function(f) { names.push({ name: f.substring(f.lastIndexOf('/') + 1), label: f === currentFileUrl ? 'open' : 'ticked' }); });
  }
  return names;
}

function closeMentionPopup() {
  const pop = document.getElementById('mention-popup');
  if (pop) pop.classList.add('hidden');
  mentionItems = [];
}

function updateMentionPopup() {
  const input = document.getElementById('chat-input');
  const pop = document.getElementById('mention-popup');
  if (!input || !pop) return;
  const m = /@([^\s@]*)$/.exec(input.value.substring(0, input.selectionStart));
  if (!m) { closeMentionPopup(); return; }
  const q = m[1].toLowerCase();
  mentionItems = mentionCandidates().filter(function(c) { return c.name.toLowerCase().indexOf(q) >= 0; });
  if (!mentionItems.length) { closeMentionPopup(); return; }
  if (mentionIndex >= mentionItems.length) mentionIndex = 0;
  pop.textContent = '';
  mentionItems.forEach(function(c, i) {
    const row = document.createElement('div');
    row.className = 'mention-item' + (i === mentionIndex ? ' active' : '');
    const label = document.createElement('b');
    label.textContent = c.label;
    row.appendChild(label);
    row.appendChild(document.createTextNode(' ' + c.name));
    row.onmousedown = function(e) { e.preventDefault(); pickMention(i); };
    pop.appendChild(row);
  });
  pop.classList.remove('hidden');
}

function pickMention(i) {
  const input = document.getElementById('chat-input');
  const item = mentionItems[i];
  if (!input || !item) return;
  const before = input.value.substring(0, input.selectionStart).replace(/@[^\s@]*$/, '@' + item.name + ' ');
  const after = input.value.substring(input.selectionStart);
  input.value = before + after;
  input.selectionStart = input.selectionEnd = before.length;
  closeMentionPopup();
  input.focus();
}

document.addEventListener('input', function(e) {
  if (e.target && e.target.id === 'chat-input') { mentionIndex = 0; updateMentionPopup(); }
});
document.addEventListener('keydown', function(e) {
  if (!e.target || e.target.id !== 'chat-input' || !mentionItems.length) return;
  if (e.key === 'ArrowDown' || e.key === 'ArrowUp')
  {
    mentionIndex = (mentionIndex + (e.key === 'ArrowDown' ? 1 : mentionItems.length - 1)) % mentionItems.length;
    updateMentionPopup();
  }
  else if (e.key === 'Enter' || e.key === 'Tab') pickMention(mentionIndex);
  else if (e.key === 'Escape') closeMentionPopup();
  else return;
  e.preventDefault();
  e.stopImmediatePropagation();
}, true);
document.addEventListener('focusout', function(e) { if (e.target && e.target.id === 'chat-input') setTimeout(closeMentionPopup, 150); });

function updateImageOrderStrip() {
  const strip = document.getElementById('image-order-strip');
  if (!strip) return;
  const files = getInputImageFiles();
  const signature = files.join('|') + '#' + currentFileUrl;
  if (signature === imageOrderSignature) return;
  imageOrderSignature = signature;
  strip.textContent = '';
  strip.classList.toggle('hidden', files.length === 0);
  files.forEach(function(f, i) {
    const chip = document.createElement('span');
    chip.className = 'image-order-chip' + (f === currentFileUrl ? ' open' : '');
    const num = document.createElement('b');
    num.textContent = 'Image ' + (i + 1);
    chip.appendChild(num);
    chip.appendChild(document.createTextNode(' ' + f.substring(f.lastIndexOf('/') + 1) + (f === currentFileUrl ? ' (open)' : '')));
    strip.appendChild(chip);
  });
}

document.addEventListener('change', function(e) {
  if (e.target && e.target.classList && e.target.classList.contains('ctx-toggle'))
  {
    updateImageOrderStrip();
    updateTickBar();
  }
});
// The open file changes in many places; a cheap signature check keeps the strip in step without hooking each one
setInterval(updateImageOrderStrip, 800);

function getSelectedContextFiles() {
  const checked = document.querySelectorAll('.ctx-toggle:checked');
  const files = [];
  checked.forEach(cb => {
    const li = cb.closest('li');
    if (li && li.dataset.type == 3) {
      files.push(li.dataset.url);
    }
  });
  return files;
}

function showView(view) {
  const workspace = document.getElementById('workspace');
  const panel = document.getElementById('panel');
  const editorCont = document.getElementById('editor-container');

  const imageCont = document.getElementById('image-container');
  if (panel) panel.classList.toggle('hidden', view !== 'browser');
  if (view === 'browser') renderStartPage();
  if (editorCont) editorCont.classList.toggle('hidden', view !== 'editor');
  if (imageCont) imageCont.classList.toggle('hidden', view !== 'image');
  const videoCont = document.getElementById('video-container');
  const modelCont = document.getElementById('model-container');
  if (videoCont) videoCont.classList.toggle('hidden', view !== 'video');
  if (modelCont) modelCont.classList.toggle('hidden', view !== 'model');
  const audioCont = document.getElementById('audio-container');
  if (audioCont) audioCont.classList.toggle('hidden', view !== 'audio');
  const markdownCont = document.getElementById('markdown-container');
  if (markdownCont) markdownCont.classList.toggle('hidden', view !== 'markdown');
  // A hidden player must not keep sounding, and a hidden 3D canvas must not keep the GPU busy
  if (view !== 'video') pauseVideoViewer();
  if (view !== 'audio') pauseAudioViewer();
  if (view !== 'markdown') pauseMarkdownMedia();
  if (view === 'model') requestAnimationFrame(resizeModelViewer);
  if (view === 'audio') requestAnimationFrame(drawAudioWave);
  updateMarkdownTools(view);
  if (view === 'markdown') showMarkdownView();

  if (view === 'video' || view === 'model' || view === 'audio' || view === 'markdown') {
    const mediaPane = document.getElementById('pane-editor');
    if (workspace && mediaPane && window.innerWidth <= 768) workspace.scrollTo({ left: mediaPane.offsetLeft, behavior: 'smooth' });
  }

  if (view === 'image') {
    const editorPane = document.getElementById('pane-editor');
    if (workspace && editorPane && window.innerWidth <= 768) workspace.scrollTo({ left: editorPane.offsetLeft, behavior: 'smooth' });
    requestAnimationFrame(renderImageCanvas);
  }

  if (view === 'editor') {
    initEditor();
    if (editor) {
      setTimeout(() => {
        editor.refresh();
        if (calmTurn !== openTurn) editor.focus();
      }, 10);
    }
    const editorPane = document.getElementById('pane-editor');
    if (workspace && editorPane && window.innerWidth <= 768) {
      workspace.scrollTo({
        left: editorPane.offsetLeft,
        behavior: 'smooth'
      });
    }
  }
}

function showSettings() {
  showDialog('setting', '');
}

function showDialog(url, data) {
  const dialog = document.getElementById('dialog');
  const content = document.getElementById('dialog-content');
  if (!dialog || !content) return;
  
  content.innerHTML = '<div class="loadsign"><div></div>Loading...</div>';
  dialog.showModal();
  makeRequest(url, data, false);
}
// ----- Languages -----
// Extension (or whole name) to CodeMirror mode. Modes the page does not start with are in languages.js, fetched when
// one of them is first needed. "prose" is written text: wrapped, spell-checked, without line numbers
const EDITOR_LANGUAGES = {
  js: 'javascript', mjs: 'javascript', cjs: 'javascript', ts: 'text/typescript', mts: 'text/typescript', cts: 'text/typescript',
  jsx: 'text/jsx', tsx: 'text/typescript-jsx', json: 'application/json', jsonl: 'application/json', ndjson: 'application/json',
  jsonc: 'application/json', json5: 'application/json', webmanifest: 'application/json', map: 'application/json',
  html: 'text/html', htm: 'text/html', xhtml: 'text/html', vue: 'text/html', svelte: 'text/html', astro: 'text/html',
  jsp: 'application/x-jsp', asp: 'application/x-aspx', aspx: 'application/x-aspx', ejs: 'application/x-ejs', erb: 'application/x-erb', php: 'application/x-httpd-php',
  css: 'text/css', scss: 'text/x-scss', less: 'text/x-less', sass: 'text/x-sass', styl: 'text/x-styl',
  xml: 'application/xml', xsd: 'application/xml', xsl: 'application/xml', xslt: 'application/xml', wsdl: 'application/xml', rss: 'application/xml', plist: 'application/xml', pom: 'application/xml', csproj: 'application/xml', kml: 'application/xml', gpx: 'application/xml',
  py: 'text/x-python', pyw: 'text/x-python', pyi: 'text/x-python', java: 'text/x-java', kt: 'text/x-kotlin', kts: 'text/x-kotlin', scala: 'text/x-scala', groovy: 'text/x-groovy', gradle: 'text/x-groovy', jenkinsfile: 'text/x-groovy',
  c: 'text/x-csrc', h: 'text/x-chdr', cpp: 'text/x-c++src', cc: 'text/x-c++src', cxx: 'text/x-c++src', hpp: 'text/x-c++hdr', hh: 'text/x-c++hdr', ino: 'text/x-c++src', cs: 'text/x-csharp', m: 'text/x-objectivec', mm: 'text/x-objectivec', glsl: 'x-shader/x-fragment', frag: 'x-shader/x-fragment', vert: 'x-shader/x-vertex',
  go: 'text/x-go', rs: 'text/x-rustsrc', swift: 'text/x-swift', dart: 'application/dart', d: 'text/x-d', zig: 'text/x-csrc',
  rb: 'text/x-ruby', gemfile: 'text/x-ruby', rakefile: 'text/x-ruby', pl: 'text/x-perl', pm: 'text/x-perl', lua: 'text/x-lua', r: 'text/x-rsrc', jl: 'text/x-julia', cr: 'text/x-crystal',
  hs: 'text/x-haskell', ml: 'text/x-ocaml', mli: 'text/x-ocaml', fs: 'text/x-fsharp', fsx: 'text/x-fsharp', clj: 'text/x-clojure', cljs: 'text/x-clojure', edn: 'text/x-clojure', erl: 'text/x-erlang', elm: 'text/x-elm', lisp: 'text/x-common-lisp', el: 'text/x-common-lisp', scm: 'text/x-scheme', rkt: 'text/x-scheme',
  sh: 'text/x-sh', bash: 'text/x-sh', zsh: 'text/x-sh', fish: 'text/x-sh', ps1: 'application/x-powershell', psm1: 'application/x-powershell', bat: 'text/plain', cmd: 'text/plain', tcl: 'text/x-tcl', awk: 'text/plain', makefile: 'text/plain', mk: 'text/plain', cmake: 'text/x-cmake', 'cmakelists.txt': 'text/x-cmake',
  sql: 'text/x-sql', yaml: 'text/x-yaml', yml: 'text/x-yaml', toml: 'text/x-toml', ini: 'text/x-properties', cfg: 'text/x-properties', conf: 'text/x-properties', properties: 'text/x-properties', env: 'text/x-properties', editorconfig: 'text/x-properties', npmrc: 'text/x-properties', service: 'text/x-properties', desktop: 'text/x-properties',
  gitignore: 'text/x-sh', gitattributes: 'text/x-sh', gitmodules: 'text/x-properties', dockerignore: 'text/x-sh', htaccess: 'text/x-nginx-conf', dockerfile: 'text/x-dockerfile', 'nginx.conf': 'text/x-nginx-conf', caddyfile: 'text/x-nginx-conf',
  proto: 'text/x-protobuf', graphql: 'text/plain', gql: 'text/plain', tf: 'text/x-ruby', hcl: 'text/x-ruby', nix: 'text/plain', prisma: 'text/plain', sol: 'text/javascript',
  vb: 'text/x-vb', vbs: 'text/x-vb', pas: 'text/x-pascal', f90: 'text/x-fortran', f: 'text/x-fortran', asm: 'text/x-gas', s: 'text/x-gas', v: 'text/x-verilog', sv: 'text/x-systemverilog', vhd: 'text/x-vhdl', vhdl: 'text/x-vhdl', hx: 'text/x-haxe', pp: 'text/x-puppet', nsi: 'text/x-nsis',
  j2: 'text/jinja2', jinja: 'text/jinja2', twig: 'text/x-twig', hbs: 'text/x-handlebars-template', mustache: 'text/x-handlebars-template', vm: 'text/velocity', tpl: 'text/x-smarty', pug: 'text/x-pug', coffee: 'text/x-coffeescript', http: 'message/http',
  tex: 'text/x-stex', sty: 'text/x-stex', bib: 'text/x-stex', csv: 'text/plain', tsv: 'text/plain', log: 'text/plain', diff: 'text/x-diff', patch: 'text/x-diff', lock: 'text/plain', srt: 'text/plain', vtt: 'text/plain', ass: 'text/plain',
  md: 'prose', markdown: 'prose', mdx: 'prose', txt: 'prose', text: 'prose', rst: 'prose', adoc: 'prose', license: 'prose', readme: 'prose', notice: 'prose', authors: 'prose', changelog: 'prose'
};
const FOUR_SPACES = /^(py|pyw|pyi|java|kt|kts|rs|cs|php|swift|c|h|cpp|cc|cxx|hpp|hh|m|mm|sql|sh|bash|ps1)$/;
let languagesLoading = null;

function languageKey(name)
{
  const file = (name || '').toLowerCase();
  if (EDITOR_LANGUAGES[file]) return file;
  if (/^(dockerfile|makefile|jenkinsfile)[.-]/.test(file)) return file.split(/[.-]/)[0];
  const ext = file.indexOf('.') < 0 ? '' : file.substring(file.lastIndexOf('.') + 1);
  return EDITOR_LANGUAGES[ext] ? ext : null;
}

function loadLanguages(done)
{
  if (!languagesLoading) languagesLoading = loadLibrary('languages.js');
  languagesLoading.then(done, function() { languagesLoading = null; });
}

// A script of /resources/lib that the page does not start with
function loadLibrary(file)
{
  return new Promise(function(ok, bad)
  {
    const script = document.createElement('script');
    script.src = '/resources/lib/' + file + '?' + (window.aetherLibraries || ''); // changes when the libraries do
    script.onload = ok;
    script.onerror = bad;
    document.head.appendChild(script);
  });
}

function knownMode(mime)
{
  const mode = CodeMirror.resolveMode(mime);
  return mode && mode.name && mode.name !== 'null' && CodeMirror.modes[mode.name] ? mode : null;
}

// How the file is indented already; null when it does not tell
function detectIndent(text)
{
  const steps = {};
  let tabs = 0, spaces = 0, last = 0;
  text.substring(0, 60000).split('\n').forEach(function(line)
  {
    if (!line.trim() || /^\s*[*#\/]/.test(line)) return;
    if (line.charAt(0) === '\t')
    {
      tabs++;
      return;
    }
    const n = /^ */.exec(line)[0].length;
    if (n) spaces++;
    const step = Math.abs(n - last);
    if (step > 1 && step <= 8) steps[step] = (steps[step] || 0) + 1;
    last = n;
  });
  if (tabs > spaces) return { tabs: true, size: 4 };
  const best = Object.keys(steps).sort(function(a, b) { return steps[b] - steps[a]; })[0];
  return best ? { tabs: false, size: Number(best) } : null;
}

// How a file is edited: its language, its indentation, and whether it is code or prose
function setEditorLanguage(name)
{
  const key = languageKey(name);
  // A name without an extension is a note more often than not; an unknown extension is some kind of data
  const prose = key ? EDITOR_LANGUAGES[key] === 'prose' : (name || '').indexOf('.') < 0;
  const mime = prose ? 'text/x-markdown' : key ? EDITOR_LANGUAGES[key] : 'text/plain';
  const markup = /html|xml|jsp|aspx|php/.test(mime);
  const apply = function() { editor.setOption('mode', knownMode(mime) || 'text/plain'); };
  apply();
  if (mime !== 'text/plain' && !knownMode(mime)) loadLanguages(function() { if (openDoc && pathName(openDoc.url) === name) apply(); });
  editor.setOption('lineNumbers', !prose);
  editor.setOption('lineWrapping', prose);
  // Prose gets the phone keyboard's word suggestions, autocorrect and capitals; CodeMirror turns all three
  // off by default, and iOS then inserts only the first letter of a chosen suggestion. Code keeps them off
  editor.setOption('spellcheck', prose);
  editor.setOption('autocorrect', prose);
  editor.setOption('autocapitalize', prose);
  editor.setOption('matchBrackets', !prose);
  editor.setOption('autoCloseBrackets', !prose);
  editor.setOption('styleActiveLine', !prose);
  editor.setOption('autoCloseTags', markup);
  editor.setOption('matchTags', markup ? { bothTags: true } : false);
  const makefile = key === 'makefile' || key === 'mk' || key === 'go';
  const indent = (openDoc ? detectIndent(openDoc.base) : null) || { tabs: makefile, size: makefile || FOUR_SPACES.test(key || '') ? 4 : 2 };
  editor.setOption('indentWithTabs', indent.tabs || key === 'makefile');
  editor.setOption('indentUnit', indent.size);
  editor.setOption('tabSize', indent.tabs ? 4 : indent.size);
  updateCursorPlace();
}

// The line and column, and what is unusual about the file, in the header of the editor
function updateCursorPlace()
{
  const el = document.getElementById('edit-label');
  if (!el || !editor) return;
  if (!openDoc)
  {
    el.textContent = '';
    return;
  }
  const c = editor.getCursor();
  el.textContent = 'Ln ' + (c.line + 1) + ', Col ' + (c.ch + 1) + (openDoc.eol === '\r\n' ? ' · CRLF' : '') + (openDoc.charset !== 'UTF-8' ? ' · ' + openDoc.charset : '');
}

// ----- Find, replace and go to line -----
const FIND_LIMIT = 20000;
let findOverlay = null;
let findMatches = [];

function editorOnScreen()
{
  const box = document.getElementById('editor-container');
  return !!(editor && openDoc && box && !box.classList.contains('hidden'));
}

function openFindBar(what)
{
  const bar = document.getElementById('find-bar');
  const input = document.getElementById('find-text');
  if (!bar || !input || !editorOnScreen()) return false;
  bar.classList.remove('hidden');
  document.getElementById('find-replace-row').classList.toggle('hidden', what !== 'replace' && document.getElementById('find-replace-row').classList.contains('hidden'));
  const chosen = editor.getSelection();
  if (what === 'line') input.value = ':';
  else if (chosen && chosen.indexOf('\n') < 0) input.value = chosen;
  else if (input.value.charAt(0) === ':') input.value = '';
  input.focus();
  if (what !== 'line') input.select();
  findInText(false);
  return true;
}

function closeFindBar()
{
  const bar = document.getElementById('find-bar');
  if (!bar || bar.classList.contains('hidden')) return;
  bar.classList.add('hidden');
  if (findOverlay && editor) editor.removeOverlay(findOverlay);
  findOverlay = null;
  if (editorOnScreen()) editor.focus();
}

// The search as a pattern, or null while there is nothing to look for or the pattern is not finished
function findPattern()
{
  const text = document.getElementById('find-text').value;
  const regex = document.getElementById('find-regex').checked;
  if (!text || (!regex && text.charAt(0) === ':' && /^:\d*$/.test(text))) return null;
  try { return new RegExp(regex ? text : text.replace(/[.*+?^$(){}|[\]\\]/g, '\\$&'), 'gm' + (document.getElementById('find-case').checked ? '' : 'i')); } catch (e) { return null; }
}

// Marks every match and goes to the first one from the cursor on (move), or only counts them
function findInText(move)
{
  const count = document.getElementById('find-count');
  const text = document.getElementById('find-text').value;
  if (findOverlay) editor.removeOverlay(findOverlay);
  findOverlay = null;
  findMatches = [];
  const line = /^:(\d+)$/.exec(text);
  if (line && !document.getElementById('find-regex').checked)
  {
    const n = Math.min(Number(line[1]), editor.lineCount()) - 1;
    editor.setCursor(Math.max(0, n), 0);
    editor.scrollIntoView({ line: Math.max(0, n), ch: 0 }, 120);
    count.textContent = 'line';
    return;
  }
  const pattern = findPattern();
  if (!pattern)
  {
    count.textContent = text && text.charAt(0) !== ':' ? 'not a pattern' : '';
    return;
  }
  const value = editor.getValue();
  for (let m = pattern.exec(value); m && findMatches.length < FIND_LIMIT; m = pattern.exec(value))
  {
    if (m[0]) findMatches.push(m);
    else pattern.lastIndex++;
  }
  findOverlay = { token: function(stream)
  {
    pattern.lastIndex = stream.pos;
    const m = pattern.exec(stream.string);
    if (m && m.index === stream.pos)
    {
      stream.pos += m[0].length || 1;
      return m[0] ? 'searching' : null;
    }
    if (m) stream.pos = m.index;
    else stream.skipToEnd();
  } };
  editor.addOverlay(findOverlay);
  if (move) findStep(0);
  else showFindCount();
}

function currentMatch()
{
  const from = editor.indexFromPos(editor.getCursor('from')), to = editor.indexFromPos(editor.getCursor('to'));
  return findMatches.findIndex(function(m) { return m.index === from && m.index + m[0].length === to; });
}

function showFindCount()
{
  const at = currentMatch();
  document.getElementById('find-count').textContent = !findMatches.length ? 'no match' : (at >= 0 ? (at + 1) + ' of ' : '') + findMatches.length + (findMatches.length === FIND_LIMIT ? '+' : '');
}

// step 1: the next match, -1: the one before, 0: the first from the start of the selection on
function findStep(step)
{
  if (!findMatches.length) return showFindCount();
  const from = editor.indexFromPos(editor.getCursor('from')), to = editor.indexFromPos(editor.getCursor('to'));
  let at;
  if (step < 0)
  {
    at = findMatches.length - 1;
    while (at >= 0 && findMatches[at].index + findMatches[at][0].length > from) at--;
    if (at < 0) at = findMatches.length - 1;
  }
  else
  {
    const start = step === 0 || currentMatch() < 0 ? from : to;
    at = findMatches.findIndex(function(m) { return m.index >= start; });
    if (at < 0) at = 0;
  }
  const m = findMatches[at];
  editor.setSelection(editor.posFromIndex(m.index), editor.posFromIndex(m.index + m[0].length), { scroll: false });
  editor.scrollIntoView({ from: editor.getCursor('from'), to: editor.getCursor('to') }, 80);
  showFindCount();
}

// $1 and $& stand for what was found, as everywhere, but only when the search is a pattern
function replacementFor(m)
{
  const text = document.getElementById('replace-text').value;
  if (!document.getElementById('find-regex').checked) return text;
  return text.replace(/\$(\$|&|\d)/g, function(all, what) { return what === '$' ? '$' : what === '&' ? m[0] : m[Number(what)] === undefined ? '' : m[Number(what)]; });
}

function replaceMatch(all)
{
  if (!findMatches.length || pendingEditReview) return;
  if (all)
  {
    const n = findMatches.length;
    editor.operation(function()
    {
      // From the last one backwards, so the earlier positions stay right; one step for undo
      for (let i = findMatches.length - 1; i >= 0; i--)
      {
        const m = findMatches[i];
        editor.replaceRange(replacementFor(m), editor.posFromIndex(m.index), editor.posFromIndex(m.index + m[0].length));
      }
    });
    showNotification(n + (n === 1 ? ' match replaced' : ' matches replaced'));
    findInText(false);
    return;
  }
  const at = currentMatch();
  if (at < 0) return findStep(0);
  const m = findMatches[at];
  const text = replacementFor(m);
  editor.replaceRange(text, editor.posFromIndex(m.index), editor.posFromIndex(m.index + m[0].length));
  editor.setCursor(editor.posFromIndex(m.index + text.length));
  findInText(true);
}

document.addEventListener('DOMContentLoaded', function()
{
  const bar = document.getElementById('find-bar');
  if (!bar) return;
  let timer = null;
  document.getElementById('find-text').addEventListener('input', function()
  {
    clearTimeout(timer);
    timer = setTimeout(function() { if (editorOnScreen()) findInText(true); }, 120);
  });
  ['find-case', 'find-regex'].forEach(function(id) { document.getElementById(id).addEventListener('change', function() { findInText(true); }); });
  bar.addEventListener('keydown', function(e)
  {
    if (e.key === 'Escape') closeFindBar();
    else if (e.key === 'Enter' && e.target.id === 'find-text')
    {
      if (/^:/.test(e.target.value)) closeFindBar();
      else findStep(e.shiftKey ? -1 : 1);
    }
    else if (e.key === 'Enter' && e.target.id === 'replace-text') replaceMatch(false);
    else return;
    e.preventDefault();
    e.stopPropagation();
  });
});

// Keys that work wherever the cursor is. The browser's own find stays for pages that are no text in the editor
document.addEventListener('keydown', function(e)
{
  const ctrl = (e.ctrlKey || e.metaKey) && !e.altKey;
  const key = e.key.toLowerCase();
  let done = false;
  if (ctrl && !e.shiftKey && key === 'p') done = openQuickOpen();
  else if (ctrl && e.shiftKey && key === 'f')
  {
    const search = document.getElementById('file-search');
    if (search)
    {
      document.getElementById('search-in-text').checked = true;
      showPane('files');
      search.focus();
      search.select();
      done = true;
    }
  }
  else if (ctrl && !e.shiftKey && key === 's')
  {
    if (openDoc) autoSave();
    else flushImageSave();
    done = true;
  }
  else if (ctrl && !e.shiftKey && key === 'f') done = openFindBar('find');
  else if (ctrl && !e.shiftKey && key === 'h') done = openFindBar('replace');
  else if (ctrl && !e.shiftKey && key === 'g') done = openFindBar('line');
  else if (e.key === 'F3' && editorOnScreen() && findMatches.length)
  {
    findStep(e.shiftKey ? -1 : 1);
    done = true;
  }
  if (!done) return;
  e.preventDefault();
  e.stopPropagation();
}, true);

// Whether an address part (still encoded) names one of the user's storages
function isStorageName(part)
{
  if (!part) return false;
  if (!window.storageNames || !window.storageNames.length) return true;
  return window.storageNames.indexOf(decodeURIComponent(part)) >= 0;
}

function initAppState() 
{
  // "//name/..." is nothing of Aether's: not read as a command either, a link must not be able to start one
  const path = window.location.pathname.startsWith('//') ? '' : window.location.pathname.substring(1);
  if (path && path !== 'home' && path !== 'welcome' && path !== 'menu') 
  {
    const parts = path.split('/');
    
    // Check for combined URL: tree/WORKING_DIR/read/FILE_PATH
    // We search for 'read' after 'tree'
    let treeIdx = -1;
    let readIdx = -1;
    for (let i = 0; i < parts.length; i++) {
      if (parts[i] === 'tree' && treeIdx === -1) treeIdx = i;
      // A folder can be called "read" too: the word divides the address only where a storage's name follows
      if (parts[i] === 'read' && readIdx === -1 && treeIdx !== -1 && isStorageName(parts[i + 1])) readIdx = i;
    }

    if (treeIdx !== -1 && readIdx !== -1 && readIdx > treeIdx) {
      // It's a combined URL
      // WD is between tree and read
      const wdParts = parts.slice(treeIdx + 1, readIdx);
      const wd = decodeURIComponent(wdParts.join('/'));
      
      // File is after read
      const fileParts = parts.slice(readIdx + 1);
      const fileUrl = decodeURIComponent(fileParts.join('/'));

      console.log("Restoring Combined State - WD:", wd, "File:", fileUrl);

      window.workingDir = wd;
      window.expandTarget = wd;
      window.openedFile = fileUrl;
      setFileName(pathName(fileUrl), true);
      // Sequential requests to ensure session is anchored
      makeRequest('tree/' + encodePath(wd), '', false, function()
      {
        makeRequest('menu', '', false);
        openFile(fileUrl);
      });
    }
    else
    {
      const command = parts[0];
      const url = decodeURIComponent(path.substring(command.length + 1));
      
      if (command === 'read') 
      {
        window.expandTarget = url;
        openFile(url, null, function() { makeRequest('menu', '', false); });
        if (isViewerFile(url)) makeRequest('menu', '', false);
      } else if (command === 'tree') 
      {
        window.expandTarget = url;
        window.workingDir = url;
        if (typeof updateActionButtons === 'function') updateActionButtons();
        makeRequest('tree/' + encodePath(url), '', false, function()
        {
          makeRequest('menu', '', false);
        });
      } else {
        makeRequest(path, '', false, function()
        {
          makeRequest('menu', '', false);
        });
      }
    }
  } else 
  {
    makeRequest('menu', '', false, () => {
      // After menu is loaded, check if session had a working dir or opened file
      if (window.workingDir || window.openedFile) {
        console.log("Restoring from session - WD:", window.workingDir, "File:", window.openedFile);
        if (window.openedFile) openFile(window.openedFile);
        if (window.workingDir) {
          // The explorer is drawn again once the server knows the way down to the project
          window.expandTarget = window.workingDir;
          makeRequest('tree/' + encodePath(window.workingDir), '', false, function() { makeRequest('menu', '', false); });
        }
      }
    });
  }
  initAI();
}

function clearChat()
{
  const history = document.getElementById('chat-history');
  if (history)
  {
    history.textContent = '';
    history.appendChild(chatStart());
  }
  wsSend(JSON.stringify({ type: 'clear_chat' }));
}

// ===== Chat session switcher (list / switch / delete-one / clear-all) =====

window.currentChatSessionId = null;

function toggleSessionMenu(event)
{
  event.stopPropagation();
  const dropdown = document.getElementById('session-dropdown');
  if (!dropdown) return;
  const opening = !dropdown.classList.contains('show');
  dropdown.classList.toggle('show');
  if (opening) wsSend(JSON.stringify({ type: 'list_sessions' }));
}

window.addEventListener('click', function() {
  const dropdown = document.getElementById('session-dropdown');
  if (dropdown) dropdown.classList.remove('show');
});

function renderSessionList(sessions, currentId)
{
  window.currentChatSessionId = currentId || null;
  const list = document.getElementById('session-list');
  if (!list) return;
  list.innerHTML = '';
  sessions = sessions || [];
  if (sessions.length === 0)
  {
    const empty = document.createElement('div');
    empty.className = 'dropdown-item';
    empty.textContent = 'No saved chats yet';
    list.appendChild(empty);
    return;
  }
  const busy = !!window.aiWorking;
  for (var i = 0; i < sessions.length; i++)
  {
    (function(sess) {
      const row = document.createElement('div');
      row.className = 'dropdown-item session-row';
      if (sess.id === window.currentChatSessionId) row.classList.add('active');

      const label = document.createElement('span');
      label.className = 'session-label';
      label.textContent = sess.title;
      row.appendChild(label);

      const meta = document.createElement('span');
      meta.className = 'session-meta';
      meta.textContent = sessionRelativeTime(sess.updated) + ' · ' + sess.count;
      row.appendChild(meta);

      const del = document.createElement('span');
      del.className = 'session-delete';
      del.textContent = '🗑';
      del.title = 'Delete this chat';
      usable(del, 'Delete the chat ' + sess.title);
      usable(row);
      del.onclick = function(e) {
        e.stopPropagation();
        if (busy) return;
        showConfirm('Delete "' + sess.title + '"?', function() { wsSend(JSON.stringify({ type: 'delete_session', id: sess.id })); }, 'Delete');
      };
      row.appendChild(del);

      if (busy) row.classList.add('disabled');
      else row.onclick = function() {
        if (sess.id !== window.currentChatSessionId) wsSend(JSON.stringify({ type: 'switch_session', id: sess.id }));
        document.getElementById('session-dropdown').classList.remove('show');
      };
      list.appendChild(row);
    })(sessions[i]);
  }
}

function sessionRelativeTime(ms)
{
  if (!ms) return '';
  const diff = Date.now() - ms;
  const mins = Math.floor(diff / 60000);
  if (mins < 1) return 'just now';
  if (mins < 60) return mins + 'm ago';
  const hours = Math.floor(mins / 60);
  if (hours < 24) return hours + 'h ago';
  return Math.floor(hours / 24) + 'd ago';
}

function clearAllSessions()
{
  if (window.aiWorking) return;
  showConfirm('Clear all saved chats? This cannot be undone.', function() { wsSend(JSON.stringify({ type: 'clear_all_sessions' })); }, 'Clear All');
}

function wsSend(message)
{
  const open = ws && ws.readyState === 1;
  if (open && wsUser) ws.send(message);
  else
  {
    // Kept and sent after the reconnect (phones drop the socket whenever the tab is backgrounded), or when the same
    // user has signed in again
    if (wsOutbox.length < 50) wsOutbox.push({ user: window.aetherUser, text: message });
    if (wsUser === '') showNotification('You are signed out. Your message will be sent when you have signed in again.');
    else if (!open && wsOutbox.length === 1) showNotification("Offline — your message will be sent when the connection is back.");
    if (open) return false;
    wsFailCount = 0;
    webConnect();
  }
  return false;
}

// ===== Agent runs: cursors, reconnect, steering, cross-device approvals =====
let wsOutbox = [];        // { user, text }: sent only for the user who wrote it
let wsUser = null;        // whose connection this is, as the server has said: '' nobody's, null not known yet
let runCursors = {};      // runId -> last applied event seq (replay de-duplication)
let runList = [];         // run summaries of this user (all devices)
let viewedRun = null;     // summary of the run working on the chat shown here
let wsPingTimer = null;
const aiClientId = (function() {
  var id = null;
  try { id = sessionStorage.getItem('aetherClientId'); } catch (e) {}
  if (!id)
  {
    id = 'c-' + Math.random().toString(36).substring(2) + Date.now().toString(36);
    try { sessionStorage.setItem('aetherClientId', id); } catch (e) {}
  }
  return id;
})();

function sendHello()
{
  if (!ws || ws.readyState !== 1) return;
  ws.send(JSON.stringify({ type: 'hello', clientId: aiClientId, visible: !document.hidden, cursors: runCursors, project: window.workingDir || undefined, chat: window.currentChatSessionId || undefined }));
  sendTreeWatch(true);
}

// The server's answer to hello. Not before it is anything of the user sent: the login may have ended meanwhile, and the
// next one may be somebody else's
function onWsWelcome(user)
{
  wsUser = user || '';
  if (!wsUser) return;
  const waiting = wsOutbox;
  wsOutbox = [];
  waiting.forEach(function(m) { if (m.user === wsUser) ws.send(m.text); });
}

function startWsKeepalive()
{
  if (wsPingTimer) clearInterval(wsPingTimer);
  wsPingTimer = setInterval(function() {
    if (ws && ws.readyState === 1) ws.send(JSON.stringify({ type: 'ping', visible: !document.hidden }));
  }, 25000);
}

// Phones freeze background tabs: coming back must reconnect at once and fetch what was missed
document.addEventListener('visibilitychange', function() {
  if (typeof wsTarget === 'undefined' || wsTarget !== 'aetherui') return;
  if (ws && ws.readyState === 1) ws.send(JSON.stringify({ type: 'ping', visible: !document.hidden }));
  else if (!document.hidden) { wsFailCount = 0; webConnect(); }
});
window.addEventListener('online', function() {
  if (typeof wsTarget === 'undefined' || wsTarget !== 'aetherui') return;
  wsFailCount = 0;
  webConnect();
});

// An answer names the question it belongs to, as it came with the card. asked: the question or its card's dataset
function answerTo(asked, obj)
{
  if (asked && asked.runId) obj.runId = asked.runId;
  if (asked && asked.requestId) obj.requestId = asked.requestId;
  return obj;
}

// The buttons of a question that has just appeared do nothing yet: the second half of a double click, or a click meant
// for what was there before, would answer what nobody has read
const QUESTION_HOLD_MS = 700;

function holdButtons(box)
{
  const buttons = box.querySelectorAll('button');
  for (let i = 0; i < buttons.length; i++) buttons[i].disabled = true;
  clearTimeout(box.holdTimer);
  box.holdTimer = setTimeout(function() { for (let i = 0; i < buttons.length; i++) buttons[i].disabled = false; }, QUESTION_HOLD_MS);
}

function isActiveRunState(state)
{
  return state === 'WORKING' || state === 'WAITING_INPUT' || state === 'REVIEWING';
}

function updateRunInList(run)
{
  if (!run) return;
  var found = false;
  for (var i = 0; i < runList.length; i++) if (runList[i].runId === run.runId) { runList[i] = run; found = true; }
  if (!found) runList.unshift(run);
  renderRunsPanel();
}

function renderRunsPanel()
{
  var needs = 0, active = 0;
  for (var i = 0; i < runList.length; i++)
  {
    if (runList[i].needsInput) needs++;
    if (isActiveRunState(runList[i].state)) active++;
  }
  var badge = document.getElementById('runs-badge');
  if (badge)
  {
    badge.textContent = needs > 0 ? String(needs) : (active > 0 ? String(active) : '');
    badge.classList.toggle('hidden', needs === 0 && active === 0);
    badge.classList.toggle('attention', needs > 0);
  }
  var headerBadge = document.getElementById('run-attention-badge');
  if (headerBadge)
  {
    headerBadge.textContent = String(needs);
    headerBadge.classList.toggle('hidden', needs === 0);
  }
  var baseTitle = document.title.replace(/^\(\d+\) /, '');
  document.title = needs > 0 ? '(' + needs + ') ' + baseTitle : baseTitle;

  var list = document.getElementById('runs-list');
  if (!list) return;
  list.innerHTML = '';
  if (runList.length === 0)
  {
    list.innerHTML = '<div class="run-empty">No agent runs yet.</div>';
    return;
  }
  runList.forEach(function(run) {
    var row = document.createElement('div');
    row.className = 'run-item';
    var chip = document.createElement('span');
    chip.className = 'run-chip state-' + String(run.state).toLowerCase();
    chip.textContent = runStateLabel(run);
    var title = document.createElement('div');
    title.className = 'run-title';
    title.textContent = run.objective || '(no message)';
    var meta = document.createElement('div');
    meta.className = 'run-meta';
    var where = run.workingDir ? run.workingDir.substring(run.workingDir.lastIndexOf('/') + 1) : '';
    meta.textContent = (run.behavior === 'autonomous' ? '🤖 task · ' : '💬 chat · ') + where + (run.todoTotal ? ' · ' + run.todoDone + '/' + run.todoTotal : '') + ' · ' + sessionRelativeTime(run.updated);
    var acts = document.createElement('div');
    acts.className = 'run-actions';
    var open = document.createElement('button');
    open.className = 'p-btn';
    open.textContent = 'Open';
    open.onclick = function(e) { e.stopPropagation(); openRun(run); };
    acts.appendChild(open);
    var changes = document.createElement('button');
    changes.className = 'p-btn';
    changes.textContent = 'Changes';
    changes.onclick = function(e) { e.stopPropagation(); wsSend(JSON.stringify({ type: 'get_changes', runId: run.runId })); };
    acts.appendChild(changes);
    if (isActiveRunState(run.state))
    {
      var stop = document.createElement('button');
      stop.className = 'p-btn review-reject';
      stop.textContent = 'Stop';
      stop.onclick = function(e) { e.stopPropagation(); wsSend(JSON.stringify({ type: 'cancel', runId: run.runId })); };
      acts.appendChild(stop);
    }
    if (run.state === 'PARKED')
    {
      var resume = document.createElement('button');
      resume.className = 'p-btn review-approve';
      resume.textContent = 'Resume';
      resume.onclick = function(e) { e.stopPropagation(); resumeRun(run); };
      acts.appendChild(resume);
      var dismiss = document.createElement('button');
      dismiss.className = 'p-btn';
      dismiss.textContent = 'Dismiss';
      dismiss.onclick = function(e) { e.stopPropagation(); wsSend(JSON.stringify({ type: 'dismiss_run', runId: run.runId })); };
      acts.appendChild(dismiss);
    }
    row.appendChild(chip);
    row.appendChild(title);
    row.appendChild(meta);
    row.appendChild(acts);
    list.appendChild(row);
  });
}

function runStateLabel(run)
{
  if (run.state === 'WAITING_INPUT') return 'needs you';
  if (run.state === 'PARKED' && run.comingBack) return 'goes on soon';
  if (run.state === 'PARKED') return run.stopReason === 'interrupted' ? 'interrupted' : 'parked';
  if (run.state === 'REVIEWING') return 'reviewing';
  if (run.state === 'WORKING') return 'working';
  if (run.state === 'COMPLETED') return 'done';
  if (run.state === 'FAILED') return 'failed';
  if (run.state === 'CANCELLED') return 'stopped';
  return String(run.state).toLowerCase();
}

function toggleRunsPanel(event)
{
  if (event) event.stopPropagation();
  var panel = document.getElementById('runs-dropdown');
  if (!panel) return;
  var opening = !panel.classList.contains('show');
  panel.classList.toggle('show', opening);
  if (opening) wsSend(JSON.stringify({ type: 'list_runs' }));
}

// A run lives in one chat of one project: bring this device to that chat
function openRun(run)
{
  var panel = document.getElementById('runs-dropdown');
  if (panel) panel.classList.remove('show');
  if (run.workingDir && run.workingDir !== window.workingDir)
  {
    window.location.href = '/run/' + run.runId;
    return;
  }
  if (run.chatSessionId && run.chatSessionId !== window.currentChatSessionId) wsSend(JSON.stringify({ type: 'switch_session', id: run.chatSessionId }));
  showPane('chat');
}

function resumeRun(run)
{
  if (!run.kept && run.workingDir && run.workingDir !== window.workingDir)
  {
    showAlert('Open the project ' + run.workingDir + ' first, then resume the run from there.', 'Resume run');
    return;
  }
  wsSend(JSON.stringify({ type: 'resume_run', runId: run.runId }));
}

// Deep link /run/<id> (from a push notification or another device)
function openRunDeepLink(runId, wd, chatId)
{
  if (!wd) { showNotification('This run is no longer available.'); return; }
  window.workingDir = wd;
  window.expandTarget = wd;
  try { history.replaceState(null, '', '/tree/' + encodePath(wd)); } catch (e) {}
  makeRequest('tree/' + encodePath(wd), '', false, function() {
    if (chatId) wsSend(JSON.stringify({ type: 'switch_session', id: chatId }));
    showPane('chat');
  });
}

// Scrolls the phone layout to one pane (the desktop shows all three anyway)
function showPane(name)
{
  var workspace = document.getElementById('workspace');
  var pane = document.getElementById('pane-' + name);
  if (workspace && pane && window.innerWidth <= 768) workspace.scrollTo({ left: pane.offsetLeft, behavior: 'smooth' });
}

// Runs whose end the chat has shown already. The list hears of it a moment later, when the user may have sent the next
// message: that late word must not make the new run look finished
let endedRuns = {};

function setViewedRun(run)
{
  // A chat that has begun with this run: the page has not heard its number before
  if (run && run.chatSessionId) window.currentChatSessionId = run.chatSessionId;
  if (run && endedRuns[run.runId] && !isActiveRunState(run.state) && run.state !== 'PARKED')
  {
    if (!viewedRun || viewedRun.runId !== run.runId) return;
    viewedRun = null;
    renderRunBanner();
    return;
  }
  viewedRun = run && (isActiveRunState(run.state) || run.state === 'PARKED') ? run : null;
  renderRunBanner();
  if (viewedRun && isActiveRunState(viewedRun.state))
  {
    if (!window.aiWorking) { setAiWorking(true); startAiStatus('Working…'); }
  }
  else if (window.aiWorking && run) setAiWorking(false);
}

function renderRunBanner()
{
  var banner = document.getElementById('run-banner');
  if (!banner) return;
  banner.innerHTML = '';
  if (!viewedRun)
  {
    banner.classList.add('hidden');
    return;
  }
  banner.classList.remove('hidden');
  var run = viewedRun;
  var chip = document.createElement('span');
  chip.className = 'run-chip state-' + String(run.state).toLowerCase();
  chip.textContent = runStateLabel(run);
  var text = document.createElement('span');
  text.className = 'run-banner-text';
  text.textContent = (run.behavior === 'autonomous' ? '🤖 ' : '') + (run.objective || '') + (run.todoTotal ? ' · ' + run.todoDone + '/' + run.todoTotal : '');
  banner.appendChild(chip);
  banner.appendChild(text);
  var acts = document.createElement('span');
  acts.className = 'run-actions';
  function btn(label, cls, fn)
  {
    var b = document.createElement('button');
    b.className = 'p-btn ' + (cls || '');
    b.textContent = label;
    b.onclick = fn;
    acts.appendChild(b);
  }
  if (run.state === 'PARKED')
  {
    btn('Resume', 'review-approve', function() { resumeRun(run); });
    btn('Dismiss', '', function() { wsSend(JSON.stringify({ type: 'dismiss_run', runId: run.runId })); });
  }
  else
  {
    if (run.behavior === 'autonomous') btn('Pause', '', function() { wsSend(JSON.stringify({ type: 'pause', runId: run.runId })); showNotification('The run pauses at the next step.'); });
    btn('Changes', '', function() { wsSend(JSON.stringify({ type: 'get_changes', runId: run.runId })); });
    btn('Stop', 'review-reject', function() { stopAiActivity(); });
  }
  banner.appendChild(acts);
}

// Plan / budget / human gate / pause cards: answered from any device with decision_response
function showDecisionCard(data)
{
  var historyEl = document.getElementById('chat-history');
  if (!historyEl) return;
  if (historyEl.querySelector('[data-request-id="' + data.requestId + '"]')) return;
  wasAtBottom = isAtBottom(historyEl);
  var block = document.createElement('div');
  block.className = 'msg ai decision-block';
  block.dataset.requestId = data.requestId;
  block.dataset.runId = data.runId;
  var header = document.createElement('div');
  header.className = 'question-header';
  var body = document.createElement('div');
  body.className = 'decision-body';
  var actions = document.createElement('div');
  actions.className = 'question-actions';
  function answer(obj) { freezeDecision(block, '✅ Answered'); wsSend(JSON.stringify({ type: 'decision_response', runId: data.runId, requestId: data.requestId, answer: obj })); }
  function button(label, cls, fn) { var b = document.createElement('button'); b.className = 'p-btn ' + (cls || ''); b.textContent = label; b.onclick = fn; actions.appendChild(b); return b; }

  if (data.type === 'plan_request')
  {
    header.textContent = '🗺️ Plan for approval';
    if (data.summary)
    {
      var sum = document.createElement('div');
      sum.className = 'patch-explain';
      sum.textContent = data.summary;
      body.appendChild(sum);
    }
    var dodLabel = document.createElement('div');
    dodLabel.className = 'decision-label';
    dodLabel.textContent = 'Definition of Done (one per line)';
    var dod = document.createElement('textarea');
    dod.className = 'decision-edit';
    dod.value = (data.dod || []).join('\n');
    var todoLabel = document.createElement('div');
    todoLabel.className = 'decision-label';
    todoLabel.textContent = 'Todo list (one per line)';
    var todos = document.createElement('textarea');
    todos.className = 'decision-edit';
    todos.value = (data.todos || []).join('\n');
    var note = document.createElement('input');
    note.type = 'text';
    note.className = 'review-reason-input';
    note.placeholder = 'Note for the AI (optional)...';
    body.appendChild(dodLabel);
    body.appendChild(dod);
    body.appendChild(todoLabel);
    body.appendChild(todos);
    body.appendChild(note);
    function lines(t) { return t.value.split('\n').map(function(x) { return x.trim(); }).filter(function(x) { return x !== ''; }); }
    button('✔ Approve', 'review-approve', function() { answer({ decision: 'approve', dod: lines(dod), todos: lines(todos), note: note.value.trim() }); });
    button('✖ Reject', 'review-reject', function() { answer({ decision: 'reject', note: note.value.trim() }); });
  }
  else if (data.type === 'budget_request')
  {
    header.textContent = '⏳ Budget reached';
    body.textContent = data.message || 'The run used its model-call budget.';
    button('+10', 'review-approve', function() { answer({ extend: 10 }); });
    button('+25', 'review-approve', function() { answer({ extend: 25 }); });
    button('+50', 'review-approve', function() { answer({ extend: 50 }); });
    button('Stop here', 'review-reject', function() { answer({ extend: 0 }); });
  }
  else if (data.type === 'human_gate')
  {
    header.textContent = '🏁 Final approval';
    var msg = document.createElement('div');
    renderChatText(msg, data.message || '');
    body.appendChild(msg);
    if (data.changes && data.changes.length)
    {
      var ch = document.createElement('div');
      ch.className = 'decision-label';
      ch.textContent = 'Changed: ' + data.changes.join(', ');
      body.appendChild(ch);
    }
    var hnote = document.createElement('input');
    hnote.type = 'text';
    hnote.className = 'review-reason-input';
    hnote.placeholder = 'What should change? (for Request changes)';
    body.appendChild(hnote);
    button('✔ Accept', 'review-approve', function() { answer({ decision: 'accept' }); });
    button('↺ Request changes', 'review-reject', function() { answer({ decision: 'revise', note: hnote.value.trim() }); });
  }
  else if (data.type === 'pause_request')
  {
    header.textContent = '⏸️ Paused';
    body.textContent = data.message || 'The run is paused.';
    button('▶ Resume', 'review-approve', function() { answer({ resume: true }); });
  }
  block.appendChild(header);
  block.appendChild(body);
  block.appendChild(actions);
  holdButtons(actions);
  historyEl.appendChild(block);
  scrollToBottomIfWatching(historyEl);
}

function freezeDecision(block, label)
{
  var actions = block.querySelector('.question-actions');
  if (actions) actions.remove();
  var inputs = block.querySelectorAll('textarea, input');
  for (var i = 0; i < inputs.length; i++) inputs[i].disabled = true;
  var header = block.querySelector('.question-header');
  if (header && label) header.textContent = label + ' — ' + header.textContent.replace(/^[^ ]+ /, '');
}

// Another device (or this one) answered: close every card still waiting for that answer
function onApprovalResolved(data)
{
  if (data.requestId && !data.kind)
  {
    var blocks = document.querySelectorAll('.decision-block[data-request-id="' + data.requestId + '"]');
    for (var i = 0; i < blocks.length; i++) if (blocks[i].querySelector('.question-actions')) freezeDecision(blocks[i], data.stopped ? '⏹️ Stopped' : '✅ Answered');
    return;
  }
  if (data.kind === 'permission')
  {
    if (pendingEditReview) resolveEditReview(!!data.granted, true);
    var modal = document.getElementById('permission-modal');
    if (modal) modal.classList.add('hidden');
    var patches = document.querySelectorAll('.patch-block');
    for (var j = 0; j < patches.length; j++)
    {
      var acts = patches[j].querySelector('.patch-actions');
      if (!acts) continue;
      acts.remove();
      var header = patches[j].querySelector('.patch-header');
      if (header) header.textContent = (data.granted ? '✅ Approved — ' : data.stopped ? '⏹️ Stopped — ' : '❌ Rejected — ') + header.textContent;
    }
  }
  else if (data.kind === 'question')
  {
    var qs = document.querySelectorAll('.question-block');
    for (var k = 0; k < qs.length; k++)
    {
      var qa = qs[k].querySelector('.question-actions');
      if (!qa) continue;
      qa.remove();
      var inputs = qs[k].querySelectorAll('input, button');
      for (var m = 0; m < inputs.length; m++) inputs[m].disabled = true;
      var qh = qs[k].querySelector('.question-header');
      if (qh) qh.textContent = data.stopped ? '⏹️ Stopped' : '✅ Answered';
    }
  }
}

function appendGateCard(data)
{
  var historyEl = document.getElementById('chat-history');
  if (!historyEl) return;
  var div = document.createElement('div');
  div.className = 'msg tool gate-card ' + (data.pass ? 'gate-pass' : 'gate-fail');
  div.textContent = (data.pass ? '✅ ' : '⛔ ') + 'Stop gate "' + data.gate + '": ' + (data.detail || '');
  historyEl.appendChild(div);
  scrollToBottomIfWatching(historyEl);
}

function appendReviewCard(data)
{
  var historyEl = document.getElementById('chat-history');
  if (!historyEl) return;
  var div = document.createElement('div');
  div.className = 'msg ai review-card verdict-' + data.verdict;
  var head = document.createElement('div');
  head.className = 'question-header';
  head.textContent = '🧐 Reviewer (' + (data.model || '') + '): ' + String(data.verdict).toUpperCase();
  div.appendChild(head);
  var issues = data.issues || [];
  for (var i = 0; i < issues.length; i++)
  {
    var it = document.createElement('div');
    it.className = 'review-issue sev-' + (issues[i].severity || 'low');
    it.textContent = '[' + (issues[i].severity || '?') + '] ' + (issues[i].file ? issues[i].file + ': ' : '') + (issues[i].problem || '');
    div.appendChild(it);
  }
  var checks = data.dodChecks || [];
  for (var j = 0; j < checks.length; j++)
  {
    var c = document.createElement('div');
    c.className = 'review-check';
    c.textContent = (checks[j].pass ? '☑ ' : '☐ ') + checks[j].item;
    div.appendChild(c);
  }
  historyEl.appendChild(div);
  scrollToBottomIfWatching(historyEl);
}

// One file of a run's changes: what happened to it, and a click opens it
function changedFileRow(f)
{
  const row = document.createElement('div');
  row.className = 'changed-file';
  // Older runs and git projects report names only
  const file = typeof f === 'string' ? { name: f, change: 'changed' } : f;
  const kind = document.createElement('span');
  kind.className = 'change-kind change-' + file.change;
  kind.textContent = file.change;
  row.appendChild(kind);
  const name = document.createElement(file.path && file.change !== 'deleted' ? 'button' : 'span');
  if (name.tagName === 'BUTTON')
  {
    name.type = 'button';
    name.className = 'link-btn';
    name.onclick = function()
    {
      document.getElementById('run-changes-modal').classList.add('hidden');
      openFileInEditor(file.path);
    };
  }
  name.textContent = file.name + (file.from ? ' (was ' + file.from + ')' : '');
  row.appendChild(name);
  return row;
}

// ----- What a run did to the files: a card at its end, with the way back -----
function appendChangesCard(data)
{
  const history = document.getElementById('chat-history');
  if (!history || !data.files || !data.files.length) return;
  const card = document.createElement('div');
  card.className = 'msg changes-card';
  card.dataset.run = data.run;
  const head = document.createElement('div');
  head.className = 'changes-head';
  card.appendChild(head);
  data.files.slice(0, 6).forEach(function(f) { card.appendChild(changedFileRow(f)); });
  if (data.files.length > 6)
  {
    const more = document.createElement('div');
    more.className = 'changes-note';
    more.textContent = 'and ' + (data.files.length - 6) + ' more';
    card.appendChild(more);
  }
  const note = document.createElement('div');
  note.className = 'changes-note';
  card.appendChild(note);
  const actions = document.createElement('div');
  actions.className = 'question-actions';
  card.appendChild(actions);
  card.changes = data;
  drawChangesCard(card);
  history.appendChild(card);
  scrollToBottomIfWatching(history);
}

function drawChangesCard(card)
{
  const data = card.changes;
  const n = data.files.length;
  card.querySelector('.changes-head').textContent = (n === 1 ? '1 file' : n + ' files') + (data.undone ? ': changes undone' : ' changed');
  card.classList.toggle('undone', !!data.undone);
  const actions = card.querySelector('.question-actions');
  actions.textContent = '';
  const button = function(text, title, run)
  {
    const b = document.createElement('button');
    b.type = 'button';
    b.className = 'p-btn';
    b.textContent = text;
    b.title = title;
    b.onclick = run;
    actions.appendChild(b);
  };
  button('Show', 'The changes, line by line', function() { wsSend(JSON.stringify({ type: 'get_changes', runId: data.run })); });
  if (data.undone) button('Put back', 'Make the changes of the AI again', function() { askUndo(data, false, false); });
  else button('Undo', 'Put every file back as it was before', function() { askUndo(data, true, false); });
  card.querySelector('.changes-note:last-of-type, .changes-note').textContent = data.commands ? 'The AI also ran ' + data.commands + (data.commands === 1 ? ' command' : ' commands') + ' on the server: Undo does not reach what those did.' : '';
}

function askUndo(data, back, force)
{
  const send = function() { wsSend(JSON.stringify({ type: back ? 'undo_run' : 'redo_run', runId: data.run, force: force })); };
  const go = function() { autoSave(send); }; // what is being typed first: it is then seen as changed since
  if (!back || force) return go();
  showConfirm('Put ' + (data.files.length === 1 ? data.files[0].name : 'these ' + data.files.length + ' files') + ' back as before the AI changed ' + (data.files.length === 1 ? 'it' : 'them') + '?' + (data.commands ? ' What the AI\'s commands did on the server stays.' : ''), go, 'Undo');
}

// Every device hears about it; the one that asked also about what was left alone
function onRunUndone(data)
{
  if (data.problem)
  {
    showNotification(data.problem, 8000);
    return;
  }
  let mine = null;
  document.querySelectorAll('.changes-card').forEach(function(card)
  {
    if (card.dataset.run !== data.run) return;
    mine = card.changes;
    card.changes.undone = data.undone;
    drawChangesCard(card);
  });
  lookForNews();
  const skipped = data.skipped || [];
  if (data.count) showNotification(data.back ? 'The changes of the AI are undone.' : 'The changes of the AI are back.');
  if (!skipped.length || !mine) return;
  const list = skipped.map(function(s) { return s.path + ' (' + s.reason + ')'; }).join(', ');
  if (skipped.every(function(s) { return s.changed; })) showConfirm('Left alone, because you or somebody else changed it after the AI: ' + list + '. ' + (data.back ? 'Undo it anyway? The present text is kept and can be put back.' : 'Put it back anyway?'), function() { askUndo(mine, data.back, true); }, data.back ? 'Undo anyway' : 'Put back');
  else showNotification('Left alone: ' + list, 12000);
}

function showRunChanges(data)
{
  var modal = document.getElementById('run-changes-modal');
  var body = document.getElementById('run-changes-body');
  if (!modal || !body) return;
  body.innerHTML = '';
  if (!data.files || !data.files.length)
  {
    var none = document.createElement('div');
    none.className = 'decision-label';
    none.textContent = 'No file changes recorded for this run.';
    body.appendChild(none);
  }
  else data.files.forEach(function(f) { body.appendChild(changedFileRow(f)); });
  if (data.diff)
  {
    var pre = document.createElement('pre');
    pre.className = 'diff-view';
    data.diff.split('\n').forEach(function(line) {
      var span = document.createElement('span');
      if (line.indexOf('+') === 0 && line.indexOf('+++') !== 0) span.className = 'diff-line-add';
      else if (line.indexOf('-') === 0 && line.indexOf('---') !== 0) span.className = 'diff-line-del';
      else if (line.indexOf('@@') === 0) span.className = 'diff-line-hunk';
      span.textContent = line + '\n';
      pre.appendChild(span);
    });
    body.appendChild(pre);
  }
  modal.classList.remove('hidden');
}

// Web Push: lets the phone ring when a run needs input or finishes while no Aether tab is open
function enablePushNotifications()
{
  if (!('serviceWorker' in navigator) || !('PushManager' in window))
  {
    showAlert('This browser does not support push notifications. On iPhone, add Aether to the Home Screen first.', 'Notifications');
    return;
  }
  if (!window.aetherVapidKey) { showAlert('Push is not configured on this server.', 'Notifications'); return; }
  navigator.serviceWorker.register('/sw.js').then(function(reg) {
    return Notification.requestPermission().then(function(perm) {
      if (perm !== 'granted') throw new Error('permission ' + perm);
      return reg.pushManager.getSubscription().then(function(existing) {
        if (existing) return existing;
        var key = window.aetherVapidKey.replace(/-/g, '+').replace(/_/g, '/');
        while (key.length % 4) key += '=';
        var raw = atob(key);
        var bytes = new Uint8Array(raw.length);
        for (var i = 0; i < raw.length; i++) bytes[i] = raw.charCodeAt(i);
        return reg.pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: bytes });
      });
    });
  }).then(function(sub) {
    wsSend(JSON.stringify({ type: 'push_subscribe', subscription: sub.toJSON() }));
  }).catch(function(e) {
    showAlert('Could not enable notifications: ' + e.message, 'Notifications');
  });
}

let aiResponseBuffer = "";
let currentResponseTarget = null;
let variantsRendered = false;
let currentAgent = null;
let aiAgents = [];
let aiModels = [];
let wasAtBottom = true;

// The chat stays at its end while answers grow, the status line comes and goes or a picture loads, until the user
// scrolls up; back at the end it follows again. wasAtBottom says which of the two it is
function isAtBottom()
{
  return wasAtBottom;
}

function scrollToBottomIfWatching(el)
{
  if (!el) return;
  if (wasAtBottom) el.scrollTop = el.scrollHeight;
  else showChatDown();
}

// The button that leads back to the end; it says so when the AI waits for an answer down there
function showChatDown()
{
  const history = document.getElementById('chat-history');
  const button = document.getElementById('chat-down');
  if (!history || !button) return;
  const far = history.scrollHeight - history.scrollTop - history.clientHeight;
  const waiting = !!history.querySelector('.patch-actions, .question-actions');
  button.classList.toggle('hidden', wasAtBottom || far < 60);
  button.classList.toggle('attention', waiting);
  button.textContent = waiting ? '↓ The AI waits for you' : '↓';
}

function chatToEnd()
{
  const history = document.getElementById('chat-history');
  if (!history) return;
  wasAtBottom = true;
  history.scrollTop = history.scrollHeight;
  showChatDown();
}

// What an empty chat shows
function chatStart()
{
  const div = document.createElement('div');
  div.className = 'msg ai chat-start';
  div.textContent = 'Ask about the open file or the whole project, or give the AI something to do.';
  return div;
}

function initAI()
{
  webSocketInit('aetherui', onAIWsOpen, onAIWsMessage, onAIWsClose);

  var history = document.getElementById('chat-history');
  if (!history || history.dataset.followed) return;
  history.dataset.followed = '1';
  let last = 0;
  history.addEventListener('scroll', function()
  {
    const top = history.scrollTop;
    if (history.scrollHeight - top - history.clientHeight < 40) wasAtBottom = true;
    else if (top < last) wasAtBottom = false; // only the user scrolls up
    last = top;
    showChatDown();
  }, { passive: true });
  const stay = function() { if (wasAtBottom) history.scrollTop = history.scrollHeight; };
  if (window.ResizeObserver) new ResizeObserver(stay).observe(history);
  history.addEventListener('load', stay, true);
  history.addEventListener('click', onChatClick);
}

function chatPaneIsEmpty()
{
  var el = document.getElementById('chat-history');
  if (!el) return false;
  return el.querySelectorAll('.msg:not(.chat-start)').length === 0;
}

// Pull-model recovery: an empty chat pane asks the server for history, closing every load-order race
function requestChatSyncIfEmpty()
{
  if (ws && ws.readyState === 1 && chatPaneIsEmpty()) ws.send(JSON.stringify({ type: 'sync_history' }));
}

function onAIWsOpen()
{
  console.log('AI WebSocket Connected');
  var status=document.getElementById('ws-status');
  if (status) status.classList.add('connected');
  sendHello();
  startWsKeepalive();
  requestChatSyncIfEmpty();
  updateCharacterBar();
  saveWaiting();
  lookForNews();
}

function onAIWsClose()
{
  console.log('AI WebSocket Disconnected');
  var status=document.getElementById('ws-status');
  if (status) status.classList.remove('connected');
}

function setAIConfig(agents, models)
{
  aiAgents = agents;
  aiModels = models;

  const agentSelect = document.getElementById('agent-select');
  const modelSelect = document.getElementById('model-select');
  const thinkingSelect = document.getElementById('thinking-mode');

  if (agentSelect)
  {
    agentSelect.innerHTML = '';
    for (var i = 0; i < agents.length; i++)
    {
      const opt = document.createElement('option');
      opt.value = agents[i].id;
      opt.textContent = agents[i].name;
      agentSelect.appendChild(opt);
    }
    onAgentChange();
  }

  if (modelSelect)
  {
    modelSelect.innerHTML = '';
    for (var i = 0; i < models.length; i++)
    {
      const opt = document.createElement('option');
      opt.value = models[i];
      // Qualified "Provider::model" ids display as "[Provider] model"
      const sepIdx = models[i].indexOf('::');
      opt.textContent = sepIdx > 0 ? '[' + models[i].substring(0, sepIdx) + '] ' + models[i].substring(sepIdx + 2) : models[i];
      modelSelect.appendChild(opt);
    }
  }

  // Add onchange listeners to save config on change
  if (modelSelect) modelSelect.onchange = function() { renderThinkingOptions(); saveAIConfig(); };
  if (thinkingSelect) thinkingSelect.onchange = saveAIConfig;

  // Restore saved settings from aether.ing.json
  restoreAIConfig();
}

// The thinking choices of a chat model. A provider that describes its models (hemera) says what each one takes:
// its efforts in the model's own order, plus "off" (and "on" when it has no efforts) where thinking can be
// switched as a whole. Null: the model reports no thinking, nothing to choose. A model the provider says nothing
// about keeps the fixed choices.
var DEFAULT_THINKING_CHOICES = ['off', 'low', 'medium', 'high'];

function thinkingChoicesFor(model)
{
  const all = window.thinkingInfo || {};
  if (!Object.prototype.hasOwnProperty.call(all, model)) return { choices: DEFAULT_THINKING_CHOICES, start: null };
  const info = all[model];
  if (!info) return null;
  const efforts = Array.isArray(info.efforts) ? info.efforts.filter(function(e) { return typeof e === 'string'; }) : [];
  const choices = efforts.slice();
  const hasOff = choices.indexOf('off') >= 0 || choices.indexOf('none') >= 0;
  if (info['switch'] === true)
  {
    if (!hasOff) choices.unshift('off');
    if (efforts.length == 0) choices.push('on');
  }
  if (choices.length == 0) return null;
  let start = null;
  // A model that only thinks when asked starts switched off; otherwise the effort it names as its default
  if (info.on === false && info['switch'] === true) start = choices.indexOf('off') >= 0 ? 'off' : 'none';
  else if (typeof info['default'] === 'string' && choices.indexOf(info['default']) >= 0) start = info['default'];
  else if (efforts.length == 0) start = info.on === false ? 'off' : 'on';
  return { choices: choices, start: start };
}

// Rebuilds the thinking selector for the chosen chat model: the choice made before is kept when this model
// offers it too, otherwise the model's own default is selected
function renderThinkingOptions(wanted)
{
  const select = document.getElementById('thinking-mode');
  const modelSelect = document.getElementById('model-select');
  if (!select || !modelSelect) return;
  const offer = thinkingChoicesFor(modelSelect.value);
  const before = wanted || select.value;
  select.textContent = '';
  select.disabled = !offer;
  const choices = offer ? offer.choices : ['off'];
  choices.forEach(function(choice)
  {
    const opt = document.createElement('option');
    opt.value = choice;
    opt.textContent = '🧠 Thinking: ' + (offer ? choice : 'none');
    select.appendChild(opt);
  });
  select.title = offer ? 'How much the model thinks before it answers' : 'This model does not think before it answers';
  if (!offer) return;
  if (choices.indexOf(before) >= 0) select.value = before;
  else if (offer.start) select.value = offer.start;
  if (typeof updateAiOptionsSummary === 'function') updateAiOptionsSummary();
}

function saveAIConfig()
{
  // Server persists AI settings transparently on each process() call
}

function restoreAIConfig()
{
  updateDictateButton();
  if (!window.aiConfig) return;
  var cfg = window.aiConfig;
  var modelSelect = document.getElementById('model-select');
  var thinkingSelect = document.getElementById('thinking-mode');
  var agentSelect = document.getElementById('agent-select');

  var imageModelSelect = document.getElementById('image-model-select');
  if (cfg.model && modelSelect) modelSelect.value = cfg.model;
  if (cfg.image_model && imageModelSelect) imageModelSelect.value = cfg.image_model;
  var videoModelSelect = document.getElementById('video-model-select');
  var model3dSelect = document.getElementById('model3d-model-select');
  if (cfg.video_model && videoModelSelect) videoModelSelect.value = cfg.video_model;
  if (cfg.model3d_model && model3dSelect) model3dSelect.value = cfg.model3d_model;
  var audioModelSelect = document.getElementById('audio-model-select');
  if (cfg.audio_model && audioModelSelect) audioModelSelect.value = cfg.audio_model;
  if (thinkingSelect) renderThinkingOptions(cfg.thinking_mode);
  if (cfg.agent_id && agentSelect)
  {
    agentSelect.value = cfg.agent_id;
    onAgentChange();
  }
  // menu.jsp re-renders the selectors hidden: re-apply the agent's visibility even without a saved agent
  else if (agentSelect) onAgentChange();
}

function repairJson(json)
{
  if (!json) return "";
  var repaired = "";
  var stack = [];
  var inString = false;
  var escaped = false;
  for (var i = 0; i < json.length; i++)
  {
    var c = json[i];
    if (inString)
    {
      repaired += c;
      if (escaped) escaped = false;
      else if (c === '\\') escaped = true;
      else if (c === '"') inString = false;
      continue;
    }
    if (c === '"')
    {
      inString = true;
      repaired += c;
      continue;
    }
    if (c === '{' || c === '[')
    {
      stack.push(c);
      repaired += c;
      continue;
    }
    if (c === '}' || c === ']')
    {
      if (stack.length > 0)
      {
        var top = stack[stack.length - 1];
        if ((c === '}' && top === '{') || (c === ']' && top === '['))
        {
          stack.pop();
          var temp = repaired.trimEnd();
          if (temp.endsWith(',')) repaired = temp.slice(0, -1);
          repaired += c;
          if (stack.length === 0) return repaired;
        }
      }
      continue;
    }
    if (/\s/.test(c))
    {
      repaired += c;
      continue;
    }
    repaired += c;
  }
  if (inString) repaired += '"';
  var tempEnd = repaired.trimEnd();
  if (tempEnd.endsWith(',')) repaired = tempEnd.slice(0, -1);
  while (stack.length > 0)
  {
    var top = stack.pop();
    if (top === '{') repaired += '}';
    else if (top === '[') repaired += ']';
  }
  return repaired;
}

function extractAndRepairJsonOld(text)
{
  if (!text) return null;
  var start = text.indexOf('{');
  if (start === -1) return null;
  var rawJson = text.substring(start).trim();
  try { return JSON.parse(rawJson); } catch (e) {}
  var lastBrace = rawJson.lastIndexOf('}');
  if (lastBrace !== -1)
  {
    try { return JSON.parse(rawJson.substring(0, lastBrace + 1)); } catch (e) {}
  }
  try { return JSON.parse(repairJson(rawJson)); } catch (e) {}
  return null;
}

function extractAndRepairJson(text)
{
  if (!text) return null;
  
  // Normalize hidden non-breaking unicode spaces
  var sanitized = text.replace(/\u00a0/g, ' ');
  var rawJson = sanitized;
  
  // Find the start of the JSON-like payload
  var startObj = sanitized.indexOf('{');
  var startArr = sanitized.indexOf('[');
  var start = -1;
  if (startObj !== -1 && startArr !== -1) start = Math.min(startObj, startArr);
  else if (startObj !== -1) start = startObj;
  else if (startArr !== -1) start = startArr;

  if (start !== -1) rawJson = sanitized.substring(start).trim();
  
  // Attempt 1: Polite native parse
  try { return JSON.parse(rawJson); } catch (e) {}
  
  // Attempt 2: Truncate at the very last bracket/brace
  var lastBrace = Math.max(rawJson.lastIndexOf('}'), rawJson.lastIndexOf(']'));
  if (lastBrace !== -1) {
    try { return JSON.parse(rawJson.substring(0, lastBrace + 1)); } catch (e) {}
  }

  // Attempt 3: Deep string repair (catches missing quotes, etc.)
  try { return JSON.parse(repairJson(rawJson)); } catch (e) {}
  
  // --- THE ULTIMATE BRUTE-FORCE EXTRACTOR ---
  // When the LLM hallucinates or breaks syntax, we target the array and extract strings.
  var variants = [];
  var sArr = sanitized.indexOf('[');
  var eArr = sanitized.lastIndexOf(']');
  
  if (sArr !== -1 && eArr > sArr) 
  {
    var content = sanitized.substring(sArr + 1, eArr);
    var i = 0;
    while (i < content.length) 
    {
      var c = content[i];
      // Skip whitespace and commas between elements
      if (/\s/.test(c) || c === ',') { i++; continue; }
      
      if (c === '"') 
      {
        // Parse string literal directly
        var str = "";
        i++; // skip open quote
        while (i < content.length) 
        {
          if (content[i] === '\\') 
          {
            str += (content[i+1] || "");
            i += 2;
          } 
          else if (content[i] === '"') 
          {
            i++; // skip close quote
            break;
          } 
          else 
          {
            str += content[i];
            i++;
          }
        }
        if (str.trim() !== "") variants.push(str);
      } 
      else if (c === '{') 
      {
        // Parse object block while respecting internal strings/escapes
        var depth = 0;
        var inStr = false;
        var escaped = false;
        var objText = "";
        while (i < content.length) 
        {
          var oc = content[i];
          objText += oc;
          if (inStr) 
          {
            if (escaped) escaped = false;
            else if (oc === '\\') escaped = true;
            else if (oc === '"') inStr = false;
          } 
          else 
          {
            if (oc === '"') inStr = true;
            else if (oc === '{') depth++;
            else if (oc === '}') 
            {
              depth--;
              if (depth === 0) { i++; break; }
            }
          }
          i++;
        }
        
        // Extract the value after the last colon in this object block
        var colonIdx = objText.lastIndexOf(':');
        if (colonIdx !== -1) 
        {
          var afterColon = objText.substring(colonIdx + 1).trim();
          // Extract the first string literal after the colon
          var strMatch = afterColon.match(/"([^"\\]*(?:\\.[^"\\]*)*)"/);
          if (strMatch) 
          {
            var val = strMatch[1].replace(/\\"/g, '"').replace(/\\n/g, '\n').replace(/\\r/g, '\r');
            if (val.trim() !== "") variants.push(val);
          }
        }
      }
      else i++;
    }
  }

  if (variants.length > 0) return variants;

  // Total failure
  return null;
}

function onAIWsMessage(event)
{
  const data = JSON.parse(event.data);
  // Run events carry a sequence number: a replay after a reconnect must not apply anything twice
  if (data.runId && data.seq)
  {
    if (data.seq <= (runCursors[data.runId] || 0)) return;
    runCursors[data.runId] = data.seq;
  }
  if (data.type === 'run_list')
  {
    runList = data.runs || [];
    renderRunsPanel();
    return;
  }
  if (data.type === 'run_update')
  {
    updateRunInList(data.run);
    if (data.viewing) setViewedRun(data.run);
    return;
  }
  if (data.type === 'tree_change')
  {
    treeApplyChanges(data.changes);
    return;
  }
  if (data.type === 'welcome') { onWsWelcome(data.user); return; }
  if (data.type === 'file_changed' || data.type === 'file_moved' || data.type === 'file_deleted') { documentNews(data); return; }
  if (data.type === 'view_state')
  {
    setViewedRun(data.run);
    if (!data.run && window.aiWorking) setAiWorking(false);
    return;
  }
  if (data.type === 'run_attach')
  {
    runCursors[data.runId] = data.fromSeq;
    // Cut off by a restart of the server: its answer begins again
    if (data.again)
    {
      aiResponseBuffer = '';
      variantsRendered = false;
    }
    if (data.fromSeq) expectToolCalls(data.runId);
    return;
  }
  if (data.type === 'user_message')
  {
    // The sender shows its own message at once; other devices learn about it here
    if (data.origin !== aiClientId) appendPictures(appendMessage('user', data.content), data.pictures);
    return;
  }
  if (data.type === 'approval_resolved') { onApprovalResolved(data); return; }
  if (data.type === 'plan_request' || data.type === 'budget_request' || data.type === 'human_gate' || data.type === 'pause_request') { showDecisionCard(data); return; }
  if (data.type === 'gate_result') { appendGateCard(data); return; }
  if (data.type === 'review_start') { updateAiStatus({ stage: 'thinking', text: 'Reviewer ' + (data.model || '') + ' is checking the work…' }); return; }
  if (data.type === 'review_verdict') { appendReviewCard(data); return; }
  if (data.type === 'run_changes') { showRunChanges(data); return; }
  if (data.type === 'run_changed') { appendChangesCard(data); return; }
  if (data.type === 'chat_summary') { appendSummaryCard(data.content); return; }
  if (data.type === 'run_undone') { onRunUndone(data); return; }
  if (data.type === 'steer_applied') { updateAiStatus({ stage: 'sending', text: 'Applying your message…' }); return; }
  if (data.type === 'error') { showNotification(data.message, 5000); return; }
  if (data.type === 'pong' || data.type === 'checkpoint' || data.type === 'run_created' || data.type === 'run_state') return;
  // Editor insertions belong to the device that asked for them
  if ((data.type === 'plaintext' || data.type === 'variants') && data.origin && data.origin !== aiClientId) return;
  if (data.type === 'chat_delta')
  {
    // SURGICAL FIX: Ignore trailing or replayed delta chunks if variants are already out
    if (variantsRendered) return;

    if (data.thinking) appendToLastMessage('', data.thinking, data.model);
    if (data.responseTarget) currentResponseTarget = data.responseTarget;
    if (data.responseType === 'variants_json')
    {
      if (data.content)
      {
        aiResponseBuffer += data.content;
        var historyEl = document.getElementById('chat-history');
        if (historyEl) wasAtBottom = isAtBottom(historyEl);
        var receivingEl = document.getElementById('variants-receiving');
        if (!receivingEl) receivingEl = createReceivingIndicator(data.model);
        var contentEl = document.getElementById('variants-receiving-content');
        if (contentEl) contentEl.textContent = 'Receiving... ' + aiResponseBuffer.length + ' chars:\n' + aiResponseBuffer;
        if (historyEl) scrollToBottomIfWatching(historyEl);
      }
    }
    else if (data.content)
    {
      appendToLastMessage(data.content, null, data.model);
    }
  } else if (data.type === 'plaintext')
  {
    // Stream content directly into the editor at end of document (never into a hidden editor behind an image), and only
    // into the file it was asked for: when the user has gone on to another one, it goes into the chat
    if (typeof data.file === 'string' && !(openDoc && (openDoc.url === data.file || (openDoc.before || []).indexOf(data.file) >= 0)))
    {
      if (strayText !== data.runId) showNotification('You have opened another file: the text of the AI goes on in the chat.', 8000);
      strayText = data.runId;
      appendToLastMessage(data.content, null, null);
    }
    else if (editor && openDoc && !pendingEditReview)
    {
      editor.operation(function() {
        // Place cursor at end of document
        var lastLine = editor.lineCount() - 1;
        var lastCh = editor.getLine(lastLine).length;
        var endCursor = { line: lastLine, ch: lastCh };
        editor.replaceRange(data.content, endCursor);
        // Move cursor to new end
        var newLastLine = editor.lineCount() - 1;
        var newCh = editor.getLine(newLastLine).length;
        editor.setCursor({ line: newLastLine, ch: newCh });
      });
    }
  } else if (data.type === 'chat_done')
  {
    if (data.runId) endedRuns[data.runId] = true;
    if (data.responseTarget) currentResponseTarget = data.responseTarget;
    
    if (data.responseType === 'variants_json')
    {
      var extractedVariants = extractVariantList(aiResponseBuffer);
      if (extractedVariants.length > 0 && !variantsRendered)
      {
        variantsRendered = true;
        renderVariants(extractedVariants, currentResponseTarget, data.model);
      }
      else if (!variantsRendered)
      {
        appendMessage('ai', '❌ Error parsing variants JSON — raw data kept above.');
      }
    }
    
    removeToolProgress();
    // Render performance statistics if available (appends to last message, which could be the variants block)
    if ((data.eval_count || data.total_duration) && data.responseType !== 'image' && data.responseType !== 'video' && data.responseType !== '3d' && data.responseType !== 'audio') renderAiStats(data);

    aiResponseBuffer = "";
    currentResponseTarget = null;
    onChatDone();
    setAiWorking(false);
  } else if (data.type === 'variants')
  {
    if (data.responseTarget) currentResponseTarget = data.responseTarget;
    // Server-pre-parsed variants (arrives after chat_done, render only if buffer parse failed)
    if (!variantsRendered && data.variants)
    {
      renderVariants(data.variants, currentResponseTarget);
      variantsRendered = true;
    }
  } else if (data.type === 'chat_history_update')
  {
    renderChatHistory(data.history);
  } else if (data.type === 'chat_error')
  {
    if (data.runId) endedRuns[data.runId] = true;
    removeToolProgress();
    resolveEditReview(false, true);
    appendMessage('ai', '❌ **Error**: ' + data.error);
    aiResponseBuffer = "";
    setAiWorking(false);
  } else if (data.type === 'permission_request')
  {
    if (!tryEditReview(data))
    {
      // File-edit tools always get the visual diff approval, never the raw JSON modal
      if (data.tool === 'patchFile' || data.tool === 'writeFile' || data.tool === 'createFile') showChatPatchApproval(data);
      else showPermissionModal(data);
    }
  } else if (data.type === 'user_question')
  {
    showUserQuestions(data);
  } else if (data.type === 'tool_progress')
  {
    updateToolProgress(data.tool, data.chars, data.delta);
  } else if (data.type === 'tool_call')
  {
    removeToolProgress();
    appendToolCall(data.tool, data.args, data.log, data.sub, data.runId);
  } else if (data.type === 'tool_result')
  {
    removeToolProgress();
    appendToolResult(data.tool, data.result, !!data.error, data.sub);
    if (!data.error && (data.tool === 'writeFile' || data.tool === 'createFile' || data.tool === 'deleteFile' || data.tool === 'mkdir' || data.tool === 'renameFile' || data.tool === 'moveFile' || data.tool === 'copyFile')) refreshTreeExplorer();
    if (!data.error && data.path && !pendingEditReview && (data.tool === 'writeFile' || data.tool === 'createFile')) openFileOfAi(data.path);
  } else if (data.type === 'todo_update')
  {
    renderTodoList(data.todos);
  } else if (data.type === 'session_list_update')
  {
    renderSessionList(data.sessions, data.currentId);
  } else if (data.type === 'notify')
  {
    // Server-side background failures (config saves, project setup) surface here
    showNotification(data.text, 8000);
  } else if (data.type === 'ai_config_update')
  {
    window.aiConfig = data.config;
    restoreAIConfig();
  } else if (data.type === 'characters_update')
  {
    renderCharacters(data);
  } else if (data.type === 'chat_status')
  {
    updateAiStatus(data);
  } else if (data.type === 'image_done')
  {
    onImageDone(data);
  } else if (data.type === 'media_done')
  {
    onMediaDone(data);
  } else if (data.type === 'monitor')
  {
    if (typeof renderMonitor === 'function') renderMonitor(data);
  }
}

// Pulls the variant texts out of a model's JSON reply regardless of the exact schema it chose;
// shared by the live chat_done and by saved command entries re-rendered from history
function extractVariantList(raw)
{
  var json = extractAndRepairJson(raw);
  var extractedVariants = [];
  if (!json) return extractedVariants;

  // Recursive crawler to dig out text variants regardless of strict schema
  function extractVars(item)
  {
    if (typeof item === 'string')
    {
      var clean = item.trim();
      // Stripping malformed prefixes like "text\n" or "text: "
      if (clean.toLowerCase().startsWith('text\n')) clean = clean.substring(5).trim();
      else if (clean.toLowerCase().startsWith('text:')) clean = clean.substring(5).trim();

      if (clean !== '') extractedVariants.push({ text: clean });
    }
    else if (Array.isArray(item))
    {
      for (var v = 0; v < item.length; v++) extractVars(item[v]);
    }
    else if (typeof item === 'object' && item !== null)
    {
      // Specifically target 'variants' or 'text' keys if they exist
      if (item.variants) extractVars(item.variants);
      else if (item.text) extractVars(item.text);
      else
      {
        // Fallback: extract string values from all keys
        var keys = Object.keys(item);
        for (var k = 0; k < keys.length; k++) extractVars(item[keys[k]]);
      }
    }
  }
  extractVars(json);
  return extractedVariants;
}

// Puts a message back into the chat input to edit and resend it
function reuseInChat(text)
{
  const input = document.getElementById('chat-input');
  if (!input) return;
  input.value = text;
  growChatInput();
  input.focus();
  input.setSelectionRange(text.length, text.length);
}

// The message box is as high as its text, up to a third of what can be seen above a keyboard. The hint in an empty box
// does not count: beside the buttons of a running task it would take six lines on a phone
function growChatInput()
{
  const input = document.getElementById('chat-input');
  if (!input) return;
  input.style.height = input.value ? 'auto' : '';
  if (!input.value) return;
  const vv = window.visualViewport, seen = vv ? Math.min(vv.height, window.innerHeight) : window.innerHeight;
  input.style.height = Math.max(42, Math.min(input.scrollHeight + 2, seen / 3)) + 'px';
}

document.addEventListener('input', function(e) { if (e.target && e.target.id === 'chat-input') growChatInput(); });
// Enter sends, Shift+Enter starts a new line. A touch keyboard has no Shift+Enter: there Enter is a new line and the
// button sends. Enter that only confirms a word of an input method (Chinese, Japanese) is left alone
document.addEventListener('keydown', function(e)
{
  if (!e.target || e.target.id !== 'chat-input' || e.key !== 'Enter' || e.isComposing || e.keyCode === 229) return;
  const touch = window.matchMedia && window.matchMedia('(hover: none) and (pointer: coarse)').matches;
  if (e.shiftKey || e.altKey || (touch && !e.ctrlKey && !e.metaKey)) return;
  e.preventDefault();
  sendChatMessage();
});

// A saved non-chatlog command: the request as the user sent it, then its result as it was delivered
function renderCommandEntry(entry, timeStr)
{
  const label = entry.label || entry.commandId || 'Command';
  appendMessage('user', entry.input ? '**' + label + '**: ' + entry.input : '**' + label + '**', null, timeStr);
  if (entry.error)
  {
    appendMessage('ai', '❌ **Error**: ' + entry.error, null, timeStr, entry.model);
    return;
  }
  if (entry.responseType === 'variants_json')
  {
    const variants = extractVariantList(entry.content || '');
    if (variants.length > 0) renderVariants(variants, entry.target, entry.model, timeStr);
    else appendMessage('ai', entry.content || '', null, timeStr, entry.model);
  }
  else if (entry.responseType === 'image') appendImageResult(entry.content, entry.input, timeStr, entry.model);
  else if (entry.responseType === 'video' || entry.responseType === '3d' || entry.responseType === 'audio') appendMediaResult(entry.responseType, entry.content, timeStr, entry.model, entry.script);
  else appendMessage('ai', entry.content || '', null, timeStr, entry.model);
}

// Chat card for an AI image: a thumbnail that opens the file
function appendImageResult(path, prompt, timeStr, model)
{
  if (!path) return;
  const msgDiv = appendMessage('ai', '🖼️ ' + pathName(path), null, timeStr, model);
  if (!msgDiv) return;
  const img = document.createElement('img');
  img.className = 'chat-image-thumb';
  img.src = imageUrlFor(path);
  img.alt = prompt || '';
  img.title = 'Open ' + pathName(path);
  img.onclick = function() { openFileInEditor(path); };
  msgDiv.querySelector('.msg-content').appendChild(img);
  scrollToBottomIfWatching(document.getElementById('chat-history'));
}

function onImageDone(data)
{
  appendImageResult(data.path, data.prompt, null, data.model);
  refreshTreeExplorer();
  if (data.imagePath && data.imagePath === imgUrl && imgDoc)
  {
    // The server already appended this layer to the layer file: mirror it so the next autosave keeps it
    if (data.layer && !imgDoc.layers.some(function(l) { return l.id === data.layer.id; }))
    {
      imgDoc.layers.push(data.layer);
      delete imgMarks[imgUrl]; // what the file holds now is not known here to the letter
      imgSelectedId = data.layer.id;
      loadLayerImages(function() { renderImageCanvas(); renderLayerPanel(); });
    }
  }
  else if (!data.imagePath) openFileOfAi(data.path);
}

// Image settings from the chat pane, sent with every message of an image agent
function imageParamsFromPane()
{
  const val = function(id) { const el = document.getElementById(id); return el ? el.value : null; };
  const chk = function(id) { const el = document.getElementById(id); return !!(el && el.checked); };
  return {
    size: val('image-size') || 'auto',
    steps: parseInt(val('image-steps'), 10) || 14,
    transparent: chk('image-transparent'),
    source: val('image-source') || 'canvas',
    vision: chk('image-vision'),
    selected: imgSelectedId || ''
  };
}

// ===== Live request status (chat_status messages) =====
let aiStatusStart = 0;
let aiStatusTimer = null;
let aiStatusText = '';
let aiStatusTtft = null;
let aiStatusEstimate = null;

function formatSeconds(s)
{
  s = Math.max(0, Math.round(s));
  return s < 60 ? s + 's' : Math.floor(s / 60) + 'm' + String(s % 60).padStart(2, '0') + 's';
}

function startAiStatus(text)
{
  aiStatusStart = Date.now();
  aiStatusTtft = null;
  aiStatusEstimate = null;
  aiStatusText = text;
  if (!aiStatusTimer) aiStatusTimer = setInterval(renderAiStatus, 500);
  renderAiStatus();
}

function updateAiStatus(data)
{
  // A reconnect in the middle of a turn resumes the line without a local start
  if (!aiStatusTimer) startAiStatus(data.text);
  aiStatusText = data.text;
  if (data.ttftMs) aiStatusTtft = data.ttftMs;
  if (data.estimateSec) aiStatusEstimate = { start: Date.now(), sec: data.estimateSec };
  else if (data.stage !== 'image') aiStatusEstimate = null;
  renderAiStatus();
}

function renderAiStatus()
{
  const el = document.getElementById('ai-status');
  if (!el) return;
  let text = '⏳ ' + aiStatusText + ' · ' + formatSeconds((Date.now() - aiStatusStart) / 1000);
  if (aiStatusTtft) text += ' · first token ' + (aiStatusTtft / 1000).toFixed(1) + 's';
  if (aiStatusEstimate)
  {
    const left = aiStatusEstimate.sec - (Date.now() - aiStatusEstimate.start) / 1000;
    text += left > 0 ? ' · ~' + formatSeconds(left) + ' left' : ' · longer than estimated';
  }
  el.textContent = text;
  el.classList.remove('hidden');
}

function stopAiStatus()
{
  if (aiStatusTimer) clearInterval(aiStatusTimer);
  aiStatusTimer = null;
  const el = document.getElementById('ai-status');
  if (el) el.classList.add('hidden');
}

function createReceivingIndicator(model)
{
  const history = document.getElementById('chat-history');
  wasAtBottom = isAtBottom(history);
  const div = document.createElement('div');
  div.id = 'variants-receiving';
  div.className = 'msg ai receiving-toggle';
  div.style.cursor = 'pointer';
  const roleName = model || 'AI';
  var metaHtml = '<div class="msg-meta"><span class="msg-role-time"><span class="msg-role">' + escapeHtml(roleName) + '</span><span class="msg-time">' + new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }) + '</span></span></div>';
  var contentDiv = document.createElement('div');
  contentDiv.className = 'msg-content';
  contentDiv.id = 'variants-receiving-content';
  contentDiv.textContent = 'Receiving...';
  div.innerHTML = metaHtml;
  div.appendChild(contentDiv);
  div.onclick = function() {
    var inner = document.getElementById('variants-receiving-content');
    if (inner)
    {
      var isCollapsed = div.classList.contains('collapsed');
      if (isCollapsed)
      {
        div.classList.remove('collapsed');
        inner.style.display = '';
      }
      else
      {
        div.classList.add('collapsed');
        inner.style.display = 'none';
      }
    }
  };
  history.appendChild(div);
  scrollToBottomIfWatching(history);
  return div;
}

// Live indicator while the LLM streams a tool call's arguments (before it can execute)
function updateToolProgress(tool, chars, delta)
{
  var historyEl = document.getElementById('chat-history');
  if (!historyEl) return;
  wasAtBottom = isAtBottom(historyEl);

  var el = document.getElementById('tool-progress');
  if (!el)
  {
    el = document.createElement('div');
    el.id = 'tool-progress';
    el.className = 'msg tool-progress';
    var head = document.createElement('div');
    head.id = 'tool-progress-head';
    el.appendChild(head);
    var body = document.createElement('pre');
    body.id = 'tool-progress-body';
    body.className = 'tool-progress-body';
    el.appendChild(body);
    historyEl.appendChild(el);
  }
  var head = document.getElementById('tool-progress-head');
  var kb = chars > 1024 ? (chars / 1024).toFixed(1) + 'k' : chars;
  if (head) head.textContent = '🛠️ Preparing ' + (tool || 'tool') + ' call... ' + kb + ' chars';

  if (delta)
  {
    var body = document.getElementById('tool-progress-body');
    if (body)
    {
      if (!body.dataset.raw) body.dataset.raw = '';
      body.dataset.raw += delta;
      // Arguments stream as JSON text; unescape the common sequences for readability
      body.textContent = body.dataset.raw.replace(/\\n/g, '\n').replace(/\\t/g, '\t').replace(/\\"/g, '"');
    }
  }
  scrollToBottomIfWatching(historyEl);
}

function removeToolProgress()
{
  var el = document.getElementById('tool-progress');
  if (el) el.remove();
}

// Open a file in the editor pane by its resolved path (no tree element required)
function openFileInEditor(fullPath)
{
  openFile(fullPath);
}

// A file the AI has made. Not while the user types into another one: the rest of their sentence would land in it
function openFileOfAi(path)
{
  if (path === currentFileUrl) return;
  if (isTyping() || pendingEditReview)
  {
    showNotification('The AI has made ' + pathName(path) + '.', 6000);
    return;
  }
  calmTurn = openTurn + 1;
  openFile(path);
}

// A file just made in the explorer
function openNewFile(path)
{
  openFile(path);
}

// Re-list the working directory in the sidebar after the AI changed files on disk
function refreshTreeExplorer()
{
  // With the socket up the server compares the watched folders and sends only the rows that changed
  if (ws && ws.readyState === 1 && treeWatchSent)
  {
    ws.send(JSON.stringify({ type: 'tree_refresh' }));
    // The server compares only watched folders: expanded ones, the first TREE_WATCH_MAX of them. A working
    // directory that is collapsed or beyond that is listed again here, which also opens it
    const row = window.workingDir ? treeFolderLi(window.workingDir) : null;
    const at = row ? treeWatchSent.split('\n').indexOf(treeFolderKey(row)) : -1;
    if (row && (row.classList.contains('collapsed') || at < 0 || at >= TREE_WATCH_MAX)) reloadTreeFolder(row);
    return;
  }
  if (!window.workingDir) return;
  var items = document.querySelectorAll('.tree-folder, .tree-provider');
  for (var i = 0; i < items.length; i++)
  {
    var el = items[i];
    if (el.dataset.id === window.workingDir || el.dataset.url === window.workingDir)
    {
      var content = el.nextElementSibling;
      if (content && (content.classList.contains('folder-content') || content.tagName === 'UL'))
      {
        if (!content.id) content.id = 'tree-' + Math.random().toString(36).substr(2, 9);
        makeRequest('tree/' + encodePath(window.workingDir), 'targetId=' + content.id, false);
        if (el.classList.contains('collapsed')) toggleFolder(el);
        return;
      }
    }
  }
  makeRequest('tree/' + encodePath(window.workingDir), '', false);
}

// One card per tool call: what is done, whether it worked, and the details on request
function toolDetails(args)
{
  if (args === null || typeof args !== 'object') return args === undefined || args === null ? '' : String(args);
  return Object.keys(args).map(function(key)
  {
    const value = args[key];
    const text = typeof value === 'string' ? value : JSON.stringify(value, null, 2);
    return key + ':' + (String(text).indexOf('\n') >= 0 ? '\n' : ' ') + text;
  }).join('\n');
}

// The history just drawn has every call of the turn at work, also those the run has yet to announce: the
// announcement then takes the card that is there
function expectToolCalls(runId)
{
  const history = document.getElementById('chat-history');
  let card = history ? history.lastElementChild : null;
  for (; card && card.classList.contains('tool-call'); card = card.previousElementSibling) if (card.classList.contains('running')) card.dataset.run = runId;
}

// What the AI wrote (a file's content, a path, a command) and what a tool answered (a web page, an MCP server) is
// shown as text, never read as markup
function appendToolCall(name, args, log, sub, runId)
{
  const history = document.getElementById('chat-history');
  if (!history) return null;
  const drawn = runId && !sub && Array.from(history.querySelectorAll('.tool-call.running')).find(function(c) { return c.dataset.run === runId && c.dataset.tool === name; });
  if (drawn)
  {
    delete drawn.dataset.run;
    drawn.querySelector('.tool-title').textContent = log || name;
    return drawn;
  }
  const card = document.createElement('div');
  card.className = 'msg tool-call running' + (sub ? ' sub-tool' : '');
  card.dataset.tool = name;
  const line = document.createElement('button');
  line.type = 'button';
  line.className = 'tool-line';
  line.title = 'Show what the tool was given';
  const title = document.createElement('span');
  title.className = 'tool-title';
  title.textContent = (sub ? '↳ ' : '') + (log || name);
  line.appendChild(title);
  const details = document.createElement('pre');
  details.className = 'tool-args hidden';
  details.textContent = toolDetails(args);
  line.onclick = function() { details.classList.toggle('hidden'); };
  card.appendChild(line);
  card.appendChild(details);
  history.appendChild(card);
  scrollToBottomIfWatching(history);
  return card;
}

// log: how the call was described, when only the saved history knows it
function appendToolResult(name, result, isError, sub, log)
{
  const history = document.getElementById('chat-history');
  if (!history) return;
  let card = Array.from(history.querySelectorAll('.tool-call.running')).find(function(c) { return c.dataset.tool === name && c.classList.contains('sub-tool') === !!sub; });
  if (!card) card = appendToolCall(name, null, log, sub);
  else if (log) card.querySelector('.tool-title').textContent = log;
  card.classList.remove('running');
  card.classList.add(isError ? 'failed' : 'done');
  const text = String(result === undefined || result === null ? '' : result).replace(/^[✅❌]\s*/u, '');
  if (text)
  {
    const outcome = document.createElement('div');
    outcome.className = 'tool-outcome';
    outcome.textContent = text;
    card.insertBefore(outcome, card.querySelector('.tool-args'));
  }
  scrollToBottomIfWatching(history);
}

function renderVariants(variants, target, model, timeStr)
{
  const history = document.getElementById('chat-history');
  wasAtBottom = isAtBottom(history);
  
  // Remove temporary indicator
  var receivingEl = document.getElementById('variants-receiving');
  if (receivingEl) receivingEl.remove();

  // Create a proper AI message block for the variants
  const msgDiv = document.createElement('div');
  msgDiv.className = 'msg ai';
  
  const time = timeStr || new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
  const roleName = model || 'AI';
  msgDiv.innerHTML = '<div class="msg-meta"><span class="msg-role-time"><span class="msg-role">' + escapeHtml(roleName) + '</span><span class="msg-time">' + time + '</span></span><span class="msg-actions"><button class="reuse-msg-btn" title="Reuse in chat input">↩</button><button class="copy-msg-btn" title="Copy Message">📋</button></span></div>';
  // Copy and reuse act on all variants at once; each variant button still inserts only itself
  const allText = variants.map(function(v) { return typeof v === 'string' ? v : (v.text || '').toString(); }).join('\n\n');
  msgDiv.querySelector('.reuse-msg-btn').onclick = function(e) { e.stopPropagation(); reuseInChat(allText); };
  msgDiv.querySelector('.copy-msg-btn').onclick = function(e) {
    e.stopPropagation();
    navigator.clipboard.writeText(allText).then(function() { showNotification("Copied to clipboard"); });
  };
  
  const contentDiv = document.createElement('div');
  contentDiv.className = 'msg-content';

  const varDiv = document.createElement('div');
  varDiv.className = 'variants-container';
  for (var i = 0; i < variants.length; i++)
  {
    // Support both {text:"..."} objects and plain strings
    var text = typeof variants[i] === 'string' ? variants[i] : (variants[i].text || '').toString();
    const btn = document.createElement('button');
    btn.className = 'p-btn variant-btn';
    btn.textContent = 'Variant ' + (i + 1) + ': ' + text;
    btn.title = text;
    const variantText = text;
    btn.onclick = function() { insertAtCursor(variantText, target); };
    varDiv.appendChild(btn);
  }
  
  contentDiv.appendChild(varDiv);
  msgDiv.appendChild(contentDiv);
  history.appendChild(msgDiv);

  scrollToBottomIfWatching(history);
}

function insertAtCursor(text, target)
{
  if (target === 'userInput')
  {
    const chatInput = document.getElementById('chat-input');
    if (chatInput)
    {
      chatInput.value = text;
      growChatInput();
      chatInput.focus();
    }
    return;
  }

  if (!editor) return;
  if (!openDoc || pendingEditReview)
  {
    showNotification('Open the document that should receive the text first.');
    return;
  }
  
  if (target === 'endContent')
  {
    const lastLine = editor.lineCount() - 1;
    const lastCh = editor.getLine(lastLine).length;
    const pos = { line: lastLine, ch: lastCh };
    editor.replaceRange('\n' + text, pos);
    editor.setCursor(editor.lineCount(), 0);
  }
  else if (editor.somethingSelected() || target === 'selectedContent') 
  {
    editor.replaceSelection(text);
  } 
  else 
  {
    const cursor = editor.getCursor();
    editor.replaceRange(text, cursor);
  }
  
  showView('editor');
  if (editor)
  {
    setTimeout(() => {
      editor.refresh();
      editor.focus();
    }, 10);
  }
}

function onAgentChange()
{
  const agentSelect = document.getElementById('agent-select');
  if (!agentSelect) return;

  if (agentSelect.dataset.agents)
  {
    try {
      const data = JSON.parse(agentSelect.dataset.agents);
      if (data && data.length > 0) aiAgents = data;
    } catch (e) { console.log('Error parsing AI agents data in onAgentChange', e); }
  }

  const agentId = agentSelect.value;
  currentAgent = null;
  if (aiAgents && aiAgents.length > 0)
  {
    for (var i = 0; i < aiAgents.length; i++)
    {
      if (aiAgents[i].id === agentId)
      {
        currentAgent = aiAgents[i];
        break;
      }
    }
  }

  // Fallback to first agent if none matched and we have agents
  if (!currentAgent && aiAgents && aiAgents.length > 0) currentAgent = aiAgents[0];

  // Image agents drive a second, image-only model plus the image settings; text agents never show them
  const isImageAgent = !!(currentAgent && currentAgent.image);
  const imageModelSelect = document.getElementById('image-model-select');
  if (imageModelSelect) imageModelSelect.classList.toggle('hidden', !isImageAgent);
  const imageControls = document.getElementById('image-ai-controls');
  if (imageControls) imageControls.classList.toggle('hidden', !isImageAgent);
  updateImageOrderStrip();
  updateCharacterBar();
  updateMediaControls();
  updateAudioControls();
  const taskOptions = document.getElementById('task-options');
  if (taskOptions) taskOptions.classList.toggle('hidden', !(currentAgent && currentAgent.behavior === 'autonomous'));
  fillReviewerSelect();

  applyAiOptionsState();
  console.log('Agent changed to:', currentAgent ? currentAgent.id : 'null', 'Commands:', currentAgent && currentAgent.commands ? currentAgent.commands.length : 0);
  renderAgentCommands();
}

// ----- AI options panel -----
// Models and generation settings sit in a panel that folds into one summary line. Open or closed is remembered
// per agent; without a remembered choice it starts open on a desktop and closed on a phone. Focusing the prompt
// on a phone folds it away (without remembering that), so the keyboard leaves room for the chat.
function aiOptionsKey()
{
  return 'aiOptionsOpen:' + (currentAgent ? currentAgent.id : '');
}

function applyAiOptionsState()
{
  const box = document.getElementById('ai-options');
  if (!box) return;
  let saved = null;
  try { saved = localStorage.getItem(aiOptionsKey()); } catch (e) {}
  const open = saved === null ? window.innerWidth > 768 : saved === '1';
  box.classList.toggle('collapsed', !open);
  updateAiOptionsSummary();
}

function toggleAiOptions()
{
  const box = document.getElementById('ai-options');
  if (!box) return;
  const open = box.classList.contains('collapsed');
  box.classList.toggle('collapsed', !open);
  try { localStorage.setItem(aiOptionsKey(), open ? '1' : '0'); } catch (e) {}
  updateAiOptionsSummary();
}

// The visible model choices without their provider tag, the thinking level when on, and the image size when set
function updateAiOptionsSummary()
{
  const summary = document.getElementById('ai-options-summary');
  if (!summary) return;
  const parts = [];
  ['model-select', 'image-model-select', 'video-model-select', 'model3d-model-select', 'audio-model-select'].forEach(function(id)
  {
    const sel = document.getElementById(id);
    if (!sel || sel.classList.contains('hidden') || sel.selectedIndex < 0) return;
    parts.push(sel.options[sel.selectedIndex].textContent.replace(/\[[^\]]*\]\s*/, '').trim());
  });
  const thinking = document.getElementById('thinking-mode');
  if (thinking && !thinking.disabled && thinking.value && thinking.value !== 'off' && thinking.value !== 'none') parts.push('🧠 ' + thinking.value);
  const imageControls = document.getElementById('image-ai-controls');
  const size = document.getElementById('image-size');
  if (imageControls && !imageControls.classList.contains('hidden') && size && size.value !== 'auto') parts.push(size.value);
  const audioControls = document.getElementById('audio-ai-controls');
  const voice = document.getElementById('audio-voice-select');
  const language = document.getElementById('audio-language');
  if (audioControls && !audioControls.classList.contains('hidden') && voice && voice.value) parts.push('🗣 ' + voice.value);
  if (audioControls && !audioControls.classList.contains('hidden') && language && language.value) parts.push('🌐 ' + language.value);
  summary.textContent = parts.length ? parts.join(' · ') : 'Options';
}

document.addEventListener('DOMContentLoaded', function()
{
  const body = document.getElementById('ai-options-body');
  if (body)
  {
    body.addEventListener('change', updateAiOptionsSummary);
    // menu.jsp re-renders the model selects; the summary follows
    const selectors = document.getElementById('ai-selectors');
    if (selectors && window.MutationObserver) new MutationObserver(updateAiOptionsSummary).observe(selectors, { childList: true });
  }
  const input = document.getElementById('chat-input');
  if (input) input.addEventListener('focus', function()
  {
    const box = document.getElementById('ai-options');
    if (box && window.innerWidth <= 768) box.classList.add('collapsed');
  });
});

// Reviewer choices mirror the text models of the model select; empty means no reviewer gate
function fillReviewerSelect()
{
  var sel = document.getElementById('task-reviewer-select');
  var models = document.getElementById('model-select');
  if (!sel || !models) return;
  var previous = sel.value || (currentAgent && currentAgent.reviewer ? currentAgent.reviewer.model : '');
  sel.innerHTML = '';
  var none = document.createElement('option');
  none.value = '';
  none.textContent = 'Reviewer: none';
  sel.appendChild(none);
  for (var i = 0; i < models.options.length; i++)
  {
    var o = document.createElement('option');
    o.value = models.options[i].value;
    o.textContent = 'Reviewer: ' + models.options[i].textContent;
    sel.appendChild(o);
  }
  if (previous) sel.value = previous;
}

function renderAgentCommands() 
{
  const container = document.getElementById('agent-commands');
  if (!container) return;
  container.innerHTML = '';
  if (!currentAgent || !currentAgent.commands) return;

  // Buttons follow the editor selection: [[SELECTED_TEXT]] commands only make sense with a selection, the rest only without
  const hasSelection = !!(editor && editor.getSelection() && editor.getSelection().trim().length > 0);
  for (var i = 0; i < currentAgent.commands.length; i++)
  {
    const cmd = currentAgent.commands[i];
    if (cmd.id === 'default') continue; // Hide default command from buttons
    const needsSelection = !!(cmd.prompt && cmd.prompt.indexOf('[[SELECTED_TEXT]]') !== -1);
    if (needsSelection !== hasSelection) continue;
    const btn = document.createElement('button');
    btn.className = 'p-btn';
    btn.textContent = cmd.label;
    btn.onclick = (function(commandId, commandLabel) {
      return function() { sendChatMessage(null, commandId, commandLabel); };
    })(cmd.id, cmd.label);
    container.appendChild(btn);
  }
}
// ----- Pictures in a message: pasted, dropped or chosen -----
// Shown above the message box until it is sent. Then they become files in the project's "pasted" folder, so they are
// still there after a reload and on other devices, and the AI's tools can use them by name
const PICTURE_FOLDER = 'pasted';
let chatPictures = [];   // { file, name, url }

function addChatPictures(files)
{
  const pictures = files.filter(function(f) { return f && f.type.indexOf('image/') === 0; });
  if (!pictures.length) return false;
  if (!window.workingDir)
  {
    showNotification('Open a project folder first: the picture is kept there.');
    return true;
  }
  pictures.forEach(function(file)
  {
    readablePicture(file, function(blob, ext)
    {
      const d = new Date();
      const two = function(n) { return String(n).padStart(2, '0'); };
      const name = 'picture-' + d.getFullYear() + two(d.getMonth() + 1) + two(d.getDate()) + '-' + two(d.getHours()) + two(d.getMinutes()) + two(d.getSeconds()) + '-' + Math.random().toString(36).substring(2, 5) + '.' + ext;
      chatPictures.push({ file: blob, name: name, url: URL.createObjectURL(blob) });
      renderChatPictures();
    });
  });
  return true;
}

// The server shows the model PNG, JPEG, GIF and BMP; any other kind the browser knows is turned into a PNG
function readablePicture(file, done)
{
  const known = { 'image/png': 'png', 'image/jpeg': 'jpg', 'image/gif': 'gif', 'image/bmp': 'bmp' }[file.type];
  if (known) return done(file, known);
  const img = new Image();
  img.onload = function()
  {
    const canvas = document.createElement('canvas');
    canvas.width = img.naturalWidth || 1024;
    canvas.height = img.naturalHeight || 1024;
    canvas.getContext('2d').drawImage(img, 0, 0, canvas.width, canvas.height);
    URL.revokeObjectURL(img.src);
    canvas.toBlob(function(blob) { done(blob, 'png'); }, 'image/png');
  };
  img.onerror = function() { showNotification('This picture cannot be read.'); };
  img.src = URL.createObjectURL(file);
}

function renderChatPictures()
{
  const strip = document.getElementById('chat-pictures');
  if (!strip) return;
  strip.textContent = '';
  strip.classList.toggle('hidden', !chatPictures.length);
  chatPictures.forEach(function(p, i)
  {
    const box = document.createElement('span');
    box.className = 'chat-picture';
    const img = document.createElement('img');
    img.src = p.url;
    img.alt = 'Picture ' + (i + 1);
    const drop = document.createElement('button');
    drop.type = 'button';
    drop.textContent = '✕';
    drop.title = 'Remove the picture';
    drop.onclick = function()
    {
      URL.revokeObjectURL(p.url);
      chatPictures.splice(i, 1);
      renderChatPictures();
    };
    box.appendChild(img);
    box.appendChild(drop);
    strip.appendChild(box);
  });
}

// Uploads the waiting pictures; done(paths) sends the message, and nothing is lost when an upload fails
function sendPictures(done)
{
  const waiting = chatPictures.slice();
  const folder = window.workingDir;
  const paths = [];
  setChatBusy('Uploading ' + (waiting.length === 1 ? 'the picture' : waiting.length + ' pictures') + '…');
  const next = function()
  {
    const p = waiting.shift();
    if (!p)
    {
      setChatBusy(null);
      chatPictures.forEach(function(c) { URL.revokeObjectURL(c.url); });
      chatPictures = [];
      renderChatPictures();
      refreshTreeExplorer();
      return done(paths);
    }
    fetch('/upload/' + encodePath(folder) + '?ajaxcall=1&name=' + encodeURIComponent(PICTURE_FOLDER + '/' + p.name), { method: 'POST', headers: { 'Content-Type': 'application/octet-stream' }, body: p.file }).then(function(r) { return r.text(); }).then(function(xml)
    {
      const reason = /<reason>([^<]*)<\/reason>/.exec(xml);
      if (!/<result>ok<\/result>/.test(xml)) throw new Error(reason && reason[1] ? reason[1] : 'the server did not take it');
      paths.push(folder + '/' + PICTURE_FOLDER + '/' + p.name);
      next();
    }).catch(function(e)
    {
      setChatBusy(null);
      showNotification('The picture could not be uploaded: ' + e.message + '. Your message is still in the box.', 9000);
    });
  };
  next();
}

let chatBusy = false;

function setChatBusy(text)
{
  chatBusy = !!text;
  const note = document.getElementById('chat-note');
  if (!note) return;
  note.textContent = text || '';
  note.classList.toggle('hidden', !text);
}

document.addEventListener('paste', function(e)
{
  if (!e.target || e.target.id !== 'chat-input' || !e.clipboardData) return;
  // Copied from an office program, text comes with a picture of itself: the text counts
  if (e.clipboardData.getData('text/plain')) return;
  if (addChatPictures(Array.from(e.clipboardData.files))) e.preventDefault();
});

document.addEventListener('DOMContentLoaded', function()
{
  const pane = document.getElementById('pane-chat');
  const picker = document.getElementById('chat-picture-file');
  if (!pane || !picker) return;
  picker.addEventListener('change', function()
  {
    addChatPictures(Array.from(picker.files));
    picker.value = '';
  });
  pane.addEventListener('dragover', function(e) { if (e.dataTransfer && Array.from(e.dataTransfer.types).indexOf('Files') >= 0) e.preventDefault(); });
  pane.addEventListener('drop', function(e)
  {
    if (!e.dataTransfer || !e.dataTransfer.files.length) return;
    e.preventDefault();
    if (!addChatPictures(Array.from(e.dataTransfer.files))) showNotification('Only pictures can be dropped here. Other files go into the explorer.');
  });
});

// ----- Dictation: speak instead of typing -----
// Recorded here, understood by the speech recognition of the model server, and put into the message box to be read
// before it is sent
const DICTATE_LIMIT = 5 * 60 * 1000;
let dictation = null;

function updateDictateButton()
{
  const button = document.getElementById('dictate-btn');
  if (button) button.classList.toggle('hidden', !(window.canDictate && navigator.mediaDevices && window.MediaRecorder));
}

function toggleDictation()
{
  if (dictation)
  {
    dictation.recorder.stop();
    return;
  }
  navigator.mediaDevices.getUserMedia({ audio: true }).then(function(stream)
  {
    const recorder = new MediaRecorder(stream);
    const parts = [];
    const began = Date.now();
    const button = document.getElementById('dictate-btn');
    recorder.ondataavailable = function(e) { if (e.data.size) parts.push(e.data); };
    const tell = function() { setChatBusy('🎤 Listening ' + formatSeconds((Date.now() - began) / 1000) + ' · press the button again when you are done'); };
    dictation = { recorder: recorder, timer: setInterval(tell, 500), limit: setTimeout(function() { recorder.stop(); }, DICTATE_LIMIT) };
    recorder.onstop = function()
    {
      clearInterval(dictation.timer);
      clearTimeout(dictation.limit);
      dictation = null;
      button.classList.remove('recording');
      button.setAttribute('aria-pressed', 'false');
      stream.getTracks().forEach(function(t) { t.stop(); });
      setChatBusy('Writing down what you said…');
      soundToWav(new Blob(parts, { type: recorder.mimeType })).then(function(wav)
      {
        return fetch('/dictate?ajaxcall=1', { method: 'POST', headers: { 'Content-Type': 'audio/wav' }, body: wav });
      }).then(function(r) { return r.text(); }).then(function(text)
      {
        const xml = new DOMParser().parseFromString(text, 'text/xml');
        const part = function(name) { const el = xml.getElementsByTagName(name)[0]; return el ? el.textContent.trim() : ''; };
        setChatBusy(null);
        if (part('result') !== 'ok') throw new Error(part('reason') || 'the server did not answer');
        if (!part('words')) showNotification('Nothing was understood.');
        else typeIntoChat(part('words'));
      }).catch(function(e)
      {
        setChatBusy(null);
        showNotification('Dictation did not work: ' + e.message, 9000);
      });
    };
    recorder.start();
    button.classList.add('recording');
    button.setAttribute('aria-pressed', 'true');
    tell();
  }, function() { showNotification('The microphone is not available. Allow it for this page in the browser.', 9000); });
}

// Browsers record in formats of their own; a 16 kHz WAV is what every speech recogniser reads
function soundToWav(blob)
{
  const rate = 16000;
  return blob.arrayBuffer().then(function(bytes)
  {
    const context = new (window.AudioContext || window.webkitAudioContext)();
    return context.decodeAudioData(bytes).then(function(sound)
    {
      context.close();
      const offline = new OfflineAudioContext(1, Math.max(1, Math.ceil(sound.duration * rate)), rate);
      const source = offline.createBufferSource();
      source.buffer = sound;
      source.connect(offline.destination);
      source.start();
      return offline.startRendering();
    });
  }).then(function(sound)
  {
    const samples = sound.getChannelData(0);
    const view = new DataView(new ArrayBuffer(44 + samples.length * 2));
    const text = function(at, t) { for (let i = 0; i < t.length; i++) view.setUint8(at + i, t.charCodeAt(i)); };
    text(0, 'RIFF'); view.setUint32(4, 36 + samples.length * 2, true); text(8, 'WAVEfmt '); view.setUint32(16, 16, true); view.setUint16(20, 1, true); view.setUint16(22, 1, true);
    view.setUint32(24, rate, true); view.setUint32(28, rate * 2, true); view.setUint16(32, 2, true); view.setUint16(34, 16, true); text(36, 'data'); view.setUint32(40, samples.length * 2, true);
    for (let i = 0; i < samples.length; i++) view.setInt16(44 + i * 2, Math.max(-1, Math.min(1, samples[i])) * 32767, true);
    return new Blob([view], { type: 'audio/wav' });
  });
}

function typeIntoChat(text)
{
  const input = document.getElementById('chat-input');
  if (!input) return;
  const at = input.selectionStart;
  const before = input.value.substring(0, at), after = input.value.substring(input.selectionEnd);
  const gap = before && !/\s$/.test(before) ? ' ' : '';
  input.value = before + gap + text + after;
  input.selectionStart = input.selectionEnd = at + gap.length + text.length;
  growChatInput();
  if (window.innerWidth > 768) input.focus();
}

function sendChatMessage(message, commandId, commandLabel, pictures)
{
  if (chatBusy) return;
  // The server composes the canvas from the saved layer file: an unsaved move must land before the request
  if (imgSaveTimer || imgSaving)
  {
    flushImageSave(function() { sendChatMessage(message, commandId, commandLabel, pictures); });
    return;
  }
  variantsRendered = false;
  aiResponseBuffer = "";
  // Remove any leftover receiving indicator from a stopped/aborted variants stream so the new turn renders at the bottom
  var staleReceiving = document.getElementById('variants-receiving');
  if (staleReceiving) staleReceiving.remove();
  const input = document.getElementById('chat-input');
  let msg = message || (input ? input.value : '');
  if (!msg && !commandId && !chatPictures.length) return;
  if (chatPictures.length)
  {
    sendPictures(function(paths) { sendChatMessage(message, commandId, commandLabel, paths); });
    return;
  }
  if (!msg && pictures) msg = 'Look at the picture.';

  const agentId = document.getElementById('agent-select').value;
  const modelId = document.getElementById('model-select').value;
  const thinkingSelect = document.getElementById('thinking-mode');
  // A model that reports no thinking is sent no choice at all
  const thinkingMode = thinkingSelect.disabled ? null : thinkingSelect.value;
  
  const fullAgentId = commandId ? agentId + ':' + commandId : agentId;

  let displayMsg = msg;
  if (commandLabel) displayMsg = msg ? '**' + commandLabel + '**: ' + msg : '**' + commandLabel + '**';

  const start = document.querySelector('#chat-history .chat-start');
  if (start) start.remove();
  if (displayMsg) appendPictures(appendMessage('user', displayMsg), pictures);
  if (input) input.value = '';
  growChatInput();

  const history = document.getElementById('chat-history');
  if (history)
  {
    chatToEnd();
  }

  const selectedText = editor ? editor.getSelection() : '';

  var payload = {
    type: 'chat',
    message: msg, // Use raw message for processing, displayMsg was for UI
    agent_id: fullAgentId,
    model_id: modelId,
    thinking_mode: thinkingMode,
    context_files: getSelectedContextFiles(),
    selected_text: selectedText,
    open_file: openDoc ? openDoc.url : ''
  };
  if (pictures && pictures.length) payload.pictures = pictures;
  if (pendingTerminalOutput) payload.terminal_output = pendingTerminalOutput;
  // Autonomous task agents: per-run plan approval and reviewer model
  if (currentAgent && currentAgent.behavior === 'autonomous')
  {
    var planGate = document.getElementById('task-plan-gate');
    var reviewer = document.getElementById('task-reviewer-select');
    payload.plan_gate = planGate ? planGate.checked : true;
    if (reviewer && reviewer.value) payload.reviewer_model = reviewer.value;
  }
  // While a run works on this chat the message steers it; interrupt mode also cuts the current answer
  if (window.aiWorking && window.steerInterrupt) payload.steer_mode = 'interrupt';
  window.steerInterrupt = false;
  if (currentAgent && currentAgent.characters)
  {
    const characterSelect = document.getElementById('character-select');
    if (characterSelect && characterSelect.value) payload.character = characterSelect.value;
  }
  ['video', 'model3d'].forEach(function(kind) {
    if (!(currentAgent && currentAgent[kind])) return;
    const mediaModel = document.getElementById(kind + '-model-select');
    if (mediaModel && mediaModel.value) payload[kind + '_model_id'] = mediaModel.value;
    payload[kind + '_params'] = mediaParamsFromPane(kind);
  });
  if (currentAgent && currentAgent.audio)
  {
    const audioModel = document.getElementById('audio-model-select');
    if (audioModel && audioModel.value) payload.audio_model_id = audioModel.value;
    payload.audio_params = audioParamsFromPane();
  }
  if (currentAgent && currentAgent.image)
  {
    const imageModel = document.getElementById('image-model-select');
    if (imageModel && imageModel.value) payload.image_model_id = imageModel.value;
    payload.image_params = imageParamsFromPane();
  }
  var steering = !!window.aiWorking;
  wsSend(JSON.stringify(payload));
  clearTerminalContext();
  if (steering) return;
  setAiWorking(true);
  startAiStatus('Sending…');
}

function sendSteerInterrupt()
{
  window.steerInterrupt = true;
  sendChatMessage();
}

function stopAiActivity()
{
  resolveEditReview(false, true);
  var stop = { type: 'stop' };
  if (viewedRun) stop.runId = viewedRun.runId;
  wsSend(JSON.stringify(stop));
  setAiWorking(false);
}

function setAiWorking(working)
{
  window.aiWorking = working; // terminal auto-error reporting must not interrupt a running turn
  const sendBtn = document.getElementById('send-btn');
  const stopBtn = document.getElementById('stop-btn');
  const interruptBtn = document.getElementById('steer-interrupt-btn');
  const input = document.getElementById('chat-input');
  // Send stays available while the AI works: a message then steers the running task
  if (sendBtn) sendBtn.classList.remove('hidden');
  if (working)
  {
    if (stopBtn) stopBtn.classList.remove('hidden');
    if (interruptBtn) interruptBtn.classList.remove('hidden');
    if (input) input.placeholder = 'Steer the running task… (applied after the current step)';
  }
  else
  {
    if (stopBtn) stopBtn.classList.add('hidden');
    if (interruptBtn) interruptBtn.classList.add('hidden');
    if (input) input.placeholder = 'Ask AI...';
    stopAiStatus();
    // Calls that never got an answer (the run was stopped)
    document.querySelectorAll('#chat-history .tool-call.running').forEach(function(card) { card.classList.remove('running'); });
  }
  growChatInput(); // the buttons that come or go leave it another width
}

let permissionAsked = null; // the question the permission window shows

function respondPermission(granted, always)
{
  var response = answerTo(permissionAsked, { type: 'permission_response', granted: granted });
  if (granted && always) response.always = true;
  var reasonInput = document.getElementById('permission-reason');
  if (!granted && reasonInput && reasonInput.value.trim()) response.reason = reasonInput.value.trim();
  if (reasonInput) reasonInput.value = '';
  wsSend(JSON.stringify(response));
  const modal = document.getElementById('permission-modal');
  if (modal) modal.classList.add('hidden');
}

function showPermissionModal(data)
{
  const modal = document.getElementById('permission-modal');
  const details = document.getElementById('permission-details');
  const msg = document.getElementById('permission-msg');
  if (modal && details && msg)
  {
    permissionAsked = data;
    var args = data.args || {}, text = data.message || ('The AI agent wants to use tool: ' + data.tool), shown = JSON.stringify(data.args, null, 2);
    if (data.tool === 'runCommand' && typeof args.command === 'string')
    {
      // Once, below, and with its own line breaks. What else the call says stays beside it
      text = text.split(args.command).join('').trim();
      var rest = Object.assign({}, args);
      delete rest.command;
      delete rest.explain;
      shown = args.command + (Object.keys(rest).length ? '\n\n' + JSON.stringify(rest, null, 2) : '');
    }
    msg.textContent = text + (data.sub ? ' (sub-agent)' : '');
    var alwaysBtn = document.getElementById('permission-always-btn');
    if (alwaysBtn) alwaysBtn.classList.toggle('hidden', !data.canAlways);
    var explainLine = data.args && data.args.explain ? 'Why: ' + data.args.explain + '\n\n' : '';
    details.textContent = explainLine + shown;
    // A reason that was typed for the question before is not meant for this one
    var reasonInput = document.getElementById('permission-reason');
    if (reasonInput) reasonInput.value = '';
    holdButtons(modal);
    modal.classList.remove('hidden');
    details.parentNode.scrollTop = 0;
  }
}

let pendingEditReview = null;
let strayText = null; // the run whose text goes into the chat, because its file is not open any more

// Mirrors AITools.ensureFullPath so client and server resolve tool paths identically
function resolveToolPath(p)
{
  if (!p) return null;
  var wd = window.workingDir;
  var clean = function(path) { return path.split('/').filter(function(part) { return part !== '' && part !== '.' && part !== '..'; }).join('/'); };
  if (p.indexOf('\\') >= 0 && p.split(/[\/\\]/).indexOf('..') >= 0) p = p.replace(/\\/g, '/');
  if ((window.storageNames || []).indexOf(p.split('/')[0]) >= 0) return clean(p);
  if (!wd || p === wd) return p;
  var tail;
  if (p.indexOf(wd + '/') === 0) tail = clean(p.substring(wd.length));
  else
  {
    var wdName = pathName(wd);
    tail = clean(p.trim().replace(/\\/g, '/'));
    if (tail.indexOf(wdName + '/') === 0) tail = tail.substring(wdName.length + 1);
    else if (tail === wdName) tail = '';
  }
  return wd + (tail ? '/' + tail : '');
}

// Inline diff review for AI file edits; returns false to fall back to the JSON permission modal
function tryEditReview(data)
{
  if (!editor || pendingEditReview) return false;
  var args = data.args || {};
  // Prefer the server-resolved path; the client-side guess can differ and load the wrong (empty) file
  var fullPath = data.fullpath || resolveToolPath(args.path);
  if (!fullPath) return false;

  var edits = null, newContent = null;
  if (data.tool === 'patchFile')
  {
    if (args.edits && args.edits.length) edits = args.edits;
    else if (typeof args.old_text === 'string') edits = [{ old_text: args.old_text, new_text: args.new_text }];
    if (!edits) return false;
    for (var i = 0; i < edits.length; i++)
    {
      if (!edits[i] || typeof edits[i].old_text !== 'string' || edits[i].old_text === '') return false;
      if (typeof edits[i].new_text !== 'string') edits[i].new_text = '';
    }
  }
  else if (data.tool === 'writeFile')
  {
    // Whole-file rewrite: only previewable against the file already open in the editor
    if (typeof args.content !== 'string' || fullPath !== currentFileUrl) return false;
    newContent = args.content;
  }
  else return false;

  if (fullPath === currentFileUrl)
  {
    if (!openDoc) return false;
    // Flush pending edits first so the server patches the same content we preview
    var settle = function(tries)
    {
      autoSave(function(stored)
      {
        var here = stored && openDoc && openDoc.url === fullPath;
        // Typed while that was saved: once more, or the server would patch a text without those words
        if (here && documentChanged() && tries > 0) return settle(tries - 1);
        if (!here || documentChanged() || !applyEditPreview(data, edits, newContent)) showChatPatchApproval(data);
      });
    };
    settle(5);
    return true;
  }

  // Another file would take the place of the one the user is typing in
  if (isTyping()) return false;

  // Target file is not open: load it through the normal read flow, then preview
  calmTurn = openTurn + 1;
  openFile(fullPath, null, function(loaded)
  {
    if (!loaded) return showChatPatchApproval(data);
    showView('editor');
    if (!openDoc || openDoc.url !== fullPath || documentChanged() || !applyEditPreview(data, edits, newContent)) showChatPatchApproval(data);
  });
  return true;
}

// Chat-pane diff approval: used when the inline editor preview is not possible
function showChatPatchApproval(data)
{
  var historyEl = document.getElementById('chat-history');
  if (!historyEl) { showPermissionModal(data); return; }
  var args = data.args || {};
  wasAtBottom = isAtBottom(historyEl);

  var block = document.createElement('div');
  block.className = 'msg ai patch-block';
  if (data.canAlways) block.dataset.canAlways = '1';
  if (data.runId) block.dataset.runId = data.runId;
  if (data.requestId) block.dataset.requestId = data.requestId;
  // Full-content proposals show at natural height (the chat log scrolls); patchFile keeps the capped diff area
  if (data.tool === 'createFile' || data.tool === 'writeFile') block.classList.add('patch-full');

  var header = document.createElement('div');
  header.className = 'patch-header';
  header.textContent = (data.sub ? '↳ (sub-agent) ' : '') + (data.message || ('🩹 ' + data.tool)) + (data.fullpath || args.path ? ' — ' + (data.fullpath || args.path) : '');
  block.appendChild(header);

  // The AI's explanation of what this change is for and how it relates to the plan
  if (args.explain)
  {
    var explain = document.createElement('div');
    explain.className = 'patch-explain';
    explain.textContent = args.explain;
    block.appendChild(explain);
  }

  var content = document.createElement('div');
  content.className = 'patch-content';
  var edits = [];
  // What the tool will use, and nothing else: replacements beside the content of a new file would only hide that
  var whole = data.tool === 'createFile' || data.tool === 'writeFile';
  if (!whole && args.edits && args.edits.length) edits = args.edits;
  else if (!whole && typeof args.old_text === 'string') edits = [{ old_text: args.old_text, new_text: args.new_text }];
  for (var i = 0; i < edits.length; i++)
  {
    if (edits[i] && typeof edits[i].old_text === 'string' && edits[i].old_text !== '')
    {
      var oldDiv = document.createElement('div');
      oldDiv.className = 'patch-remove';
      oldDiv.textContent = edits[i].old_text;
      content.appendChild(oldDiv);
    }
    if (edits[i] && typeof edits[i].new_text === 'string' && edits[i].new_text !== '')
    {
      var newDiv = document.createElement('div');
      newDiv.className = 'patch-add';
      newDiv.textContent = edits[i].new_text;
      content.appendChild(newDiv);
    }
  }
  if (edits.length === 0 && typeof args.content === 'string' && args.content !== '')
  {
    var contentDiv = document.createElement('div');
    contentDiv.className = 'patch-add';
    contentDiv.textContent = args.content;
    content.appendChild(contentDiv);
  }
  if (!content.hasChildNodes())
  {
    var raw = document.createElement('div');
    raw.textContent = JSON.stringify(args, null, 2);
    content.appendChild(raw);
  }
  block.appendChild(content);

  var actions = document.createElement('div');
  actions.className = 'patch-actions';
  buildPatchActions(actions, block);
  block.appendChild(actions);

  historyEl.appendChild(block);
  scrollToBottomIfWatching(historyEl);
}

function buildPatchActions(actions, block)
{
  actions.innerHTML = '';
  actions.classList.remove('reason-mode');
  var approve = document.createElement('button');
  approve.className = 'p-btn review-approve';
  approve.textContent = '✔ Approve';
  approve.onclick = function() { resolveChatPatch(block, true, null); };
  var reject = document.createElement('button');
  reject.className = 'p-btn review-reject';
  reject.textContent = '✖ Reject';
  reject.onclick = function() {
    actions.innerHTML = '';
    actions.classList.add('reason-mode');
    var input = document.createElement('input');
    input.type = 'text';
    input.className = 'review-reason-input';
    input.placeholder = 'Why reject? The AI will revise based on this...';
    var send = document.createElement('button');
    send.className = 'p-btn review-reject';
    send.textContent = 'Send Rejection';
    var doReject = function() { resolveChatPatch(block, false, input.value.trim()); };
    send.onclick = doReject;
    input.onkeydown = function(e) { if (e.key === 'Enter') doReject(); };
    var back = document.createElement('button');
    back.className = 'p-btn';
    back.textContent = 'Back';
    back.onclick = function() { buildPatchActions(actions, block); };
    actions.appendChild(input);
    actions.appendChild(send);
    actions.appendChild(back);
    input.focus();
  };
  actions.appendChild(approve);
  if (block.dataset.canAlways === '1')
  {
    var always = document.createElement('button');
    always.className = 'p-btn review-approve';
    always.textContent = '✔ Always (this run)';
    always.title = 'Approve, and let this run use the same tool without asking again';
    always.onclick = function() { resolveChatPatch(block, true, null, true); };
    actions.appendChild(always);
  }
  actions.appendChild(reject);
  holdButtons(actions);
}

function resolveChatPatch(block, granted, reason, always)
{
  var actions = block.querySelector('.patch-actions');
  if (actions) actions.remove();
  var header = block.querySelector('.patch-header');
  if (header) header.textContent = (granted ? '✅ Approved — ' : '❌ Rejected — ') + header.textContent;
  var response = answerTo(block.dataset, { type: 'permission_response', granted: granted });
  if (!granted && reason) response.reason = reason;
  if (granted && always) response.always = true;
  wsSend(JSON.stringify(response));
}

// Inline card for the askUser tool: the AI asks one or more questions, each with option buttons plus a free-text answer
function showUserQuestions(data)
{
  var historyEl = document.getElementById('chat-history');
  if (!historyEl) return;
  wasAtBottom = isAtBottom(historyEl);

  var block = document.createElement('div');
  block.className = 'msg ai question-block';
  if (data.runId) block.dataset.runId = data.runId;
  if (data.requestId) block.dataset.requestId = data.requestId;

  var header = document.createElement('div');
  header.className = 'question-header';
  header.textContent = '❓ The AI needs your input';
  block.appendChild(header);

  var questions = data.questions || [];
  for (var i = 0; i < questions.length; i++)
  {
    var q = questions[i] || {};
    var item = document.createElement('div');
    item.className = 'question-item';
    item.dataset.question = q.question || '';

    var text = document.createElement('div');
    text.className = 'question-text';
    text.textContent = q.question || '';
    item.appendChild(text);

    var opts = document.createElement('div');
    opts.className = 'question-options';

    var input = document.createElement('input');
    input.type = 'text';
    input.className = 'review-reason-input question-free';
    input.placeholder = 'Or type your own answer...';
    input.oninput = (function(container, field) {
      return function() {
        // A typed answer overrides any picked option
        if (field.value.trim() === '') return;
        var all = container.querySelectorAll('.q-opt');
        for (var k = 0; k < all.length; k++) all[k].classList.remove('selected');
      };
    })(opts, input);
    input.onkeydown = (function(card) { return function(e) { if (e.key === 'Enter') resolveUserQuestions(card); }; })(block);

    var options = q.options || [];
    for (var j = 0; j < options.length; j++)
    {
      var opt = document.createElement('button');
      opt.className = 'p-btn q-opt';
      opt.textContent = options[j];
      opt.onclick = (function(btn, container, field) {
        return function() {
          var wasSelected = btn.classList.contains('selected');
          var all = container.querySelectorAll('.q-opt');
          for (var k = 0; k < all.length; k++) all[k].classList.remove('selected');
          if (!wasSelected)
          {
            btn.classList.add('selected');
            field.value = '';
          }
        };
      })(opt, opts, input);
      opts.appendChild(opt);
    }

    item.appendChild(opts);
    item.appendChild(input);
    block.appendChild(item);
  }

  var actions = document.createElement('div');
  actions.className = 'question-actions';
  var send = document.createElement('button');
  send.className = 'p-btn review-approve';
  send.textContent = 'Send Answers';
  send.onclick = function() { resolveUserQuestions(block); };
  actions.appendChild(send);
  holdButtons(actions);
  block.appendChild(actions);

  historyEl.appendChild(block);
  scrollToBottomIfWatching(historyEl);
}

function resolveUserQuestions(block)
{
  var answers = [];
  var items = block.querySelectorAll('.question-item');
  for (var i = 0; i < items.length; i++)
  {
    var free = items[i].querySelector('.question-free');
    var selected = items[i].querySelector('.q-opt.selected');
    var answer = free && free.value.trim() !== '' ? free.value.trim() : (selected ? selected.textContent : '');
    answers.push({ question: items[i].dataset.question, answer: answer });
  }

  // Freeze the card: keep the picked options visible, drop the empty inputs and the send button
  var actions = block.querySelector('.question-actions');
  if (actions) actions.remove();
  var frees = block.querySelectorAll('.question-free');
  for (var i = 0; i < frees.length; i++)
  {
    if (frees[i].value.trim() === '') frees[i].remove();
    else frees[i].disabled = true;
  }
  var btns = block.querySelectorAll('.q-opt');
  for (var i = 0; i < btns.length; i++) btns[i].disabled = true;
  var header = block.querySelector('.question-header');
  if (header) header.textContent = '✅ Answered';

  wsSend(JSON.stringify(answerTo(block.dataset, { type: 'question_response', answers: answers })));
}

function applyEditPreview(data, edits, wholeNewContent)
{
  if (!editor || !openDoc) return false;
  var content = editor.getValue();
  var planned = [];

  if (wholeNewContent !== null && wholeNewContent !== undefined)
  {
    // writeFile: reduce the whole-file replacement to its changed region
    var splice = computeSplice(content, unixLineEnds(wholeNewContent));
    if (splice.deleteCount === 0 && splice.text.length === 0) return false;
    planned.push({ idx: splice.start, oldLen: splice.deleteCount, text: splice.text });
  }
  else
  {
    for (var i = 0; i < edits.length; i++)
    {
      var oldText = unixLineEnds(edits[i].old_text);
      var pos = content.indexOf(oldText);
      if (pos === -1 || content.indexOf(oldText, pos + 1) !== -1) return false;
      planned.push({ idx: pos, oldLen: oldText.length, text: unixLineEnds(edits[i].new_text) });
    }
    // Overlapping regions cannot be previewed reliably
    planned.sort(function(a, b) { return a.idx - b.idx; });
    for (var i = 1; i < planned.length; i++)
      if (planned[i].idx < planned[i - 1].idx + planned[i - 1].oldLen) return false;
  }

  // The preview shows old and new side by side in the text itself; text and undo history of before are put back when
  // the user has decided, so the preview never becomes part of either
  pendingEditReview = { data: data, original: content, history: editor.getHistory(), planned: planned };
  quietly(function()
  {
    editor.operation(function()
    {
      // Apply from the last region backwards so earlier character indices stay valid
      for (var i = planned.length - 1; i >= 0; i--)
      {
        var p = planned[i];
        var from = editor.posFromIndex(p.idx);
        var mid = editor.posFromIndex(p.idx + p.oldLen);
        editor.replaceRange(p.text, mid, mid);
        var end = editor.posFromIndex(p.idx + p.oldLen + p.text.length);
        if (p.oldLen > 0) editor.markText(from, mid, { className: 'diff-removed' });
        if (p.text.length > 0) editor.markText(mid, end, { className: 'diff-added' });
      }
    });
  });
  editor.setOption('readOnly', true);
  showReviewBar(data);
  showView('editor');
  editor.scrollIntoView(editor.posFromIndex(planned[0].idx), 100);
  return true;
}

function showReviewBar(data)
{
  var container = document.getElementById('editor-container');
  if (!container) return;
  var bar = document.getElementById('edit-review-bar');
  if (!bar)
  {
    bar = document.createElement('div');
    bar.id = 'edit-review-bar';
    bar.className = 'edit-review-bar';
    container.appendChild(bar);
  }
  bar.innerHTML = '';
  bar.classList.remove('reason-mode');
  var label = document.createElement('span');
  label.textContent = '🩹 AI edit: ' + (data.args && data.args.path ? data.args.path : '');
  var approve = document.createElement('button');
  approve.className = 'p-btn review-approve';
  approve.textContent = '✔ Approve';
  approve.onclick = function() { resolveEditReview(true, false); };
  var reject = document.createElement('button');
  reject.className = 'p-btn review-reject';
  reject.textContent = '✖ Reject';
  reject.onclick = function() { showRejectReasonInput(bar, data); };
  bar.appendChild(label);
  if (data.args && data.args.explain)
  {
    var why = document.createElement('span');
    why.className = 'review-explain';
    why.textContent = data.args.explain;
    bar.appendChild(why);
  }
  bar.appendChild(approve);
  bar.appendChild(reject);
  holdButtons(bar);
}

// Ask why the patch is rejected; the reason is fed back to the LLM as the tool result
function showRejectReasonInput(bar, data)
{
  bar.innerHTML = '';
  bar.classList.add('reason-mode');
  var input = document.createElement('input');
  input.type = 'text';
  input.className = 'review-reason-input';
  input.placeholder = 'Why reject? The AI will revise based on this...';
  var send = document.createElement('button');
  send.className = 'p-btn review-reject';
  send.textContent = 'Send Rejection';
  var doReject = function() { resolveEditReview(false, false, input.value.trim()); };
  send.onclick = doReject;
  input.onkeydown = function(e) { if (e.key === 'Enter') doReject(); };
  var back = document.createElement('button');
  back.className = 'p-btn';
  back.textContent = 'Back';
  back.onclick = function() { showReviewBar(data); };
  bar.appendChild(input);
  bar.appendChild(send);
  bar.appendChild(back);
  input.focus();
}

function resolveEditReview(granted, skipResponse, reason)
{
  if (!pendingEditReview || !editor) return;
  var r = pendingEditReview;
  pendingEditReview = null;

  var bar = document.getElementById('edit-review-bar');
  if (bar) bar.remove();

  editor.setOption('readOnly', false);
  quietly(function()
  {
    editor.operation(function()
    {
      var scroll = editor.getScrollInfo();
      editor.setValue(r.original);
      editor.setHistory(r.history);
      // An approved edit is one step: undo takes the whole of it back
      if (granted) for (var i = r.planned.length - 1; i >= 0; i--)
      {
        var p = r.planned[i];
        editor.replaceRange(p.text, editor.posFromIndex(p.idx), editor.posFromIndex(p.idx + p.oldLen), '+ai');
      }
      editor.setCursor(editor.posFromIndex(r.planned[0].idx), null, { scroll: false });
      editor.scrollTo(null, scroll.top);
    });
  });

  if (granted && openDoc)
  {
    // The server writes exactly this text; its news of the new version follows (file_changed)
    var written = storedChange(openDoc, editor.getValue());
    openDoc.raw = written.raw;
    openDoc.base = editor.getValue();
    setSaveStatus('saved');
  }
  if (!skipResponse)
  {
    var response = answerTo(r.data, { type: 'permission_response', granted: granted });
    if (!granted && reason) response.reason = reason;
    wsSend(JSON.stringify(response));
  }
}

// A name that is not Aether's own (the model's name, as its server reports it) for use inside markup
function escapeHtml(text)
{
  return String(text).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;').replace(/'/g, '&#39;');
}

// ----- Text in the chat -----
// Markdown as the viewer draws it (marked, then the same whitelist), with two differences: HTML in a message is text to
// be read, and nothing is loaded from other sites by itself. A picture address the AI was talked into could otherwise
// carry what it knows to a stranger's server, without a click
const CHAT_CODE_NAMES = { python: 'py', python3: 'py', javascript: 'js', node: 'js', typescript: 'ts', shell: 'sh', console: 'sh', terminal: 'sh', zsh: 'sh', 'c++': 'cpp', 'c#': 'cs', csharp: 'cs', golang: 'go', rust: 'rs', ruby: 'rb', kotlin: 'kt', perl: 'pl', haskell: 'hs', powershell: 'ps1', markdown: 'md', docker: 'dockerfile', objectivec: 'm', text: 'txt', plaintext: 'txt' };
const CHAT_HIGHLIGHT_LIMIT = 30000;
let chatMarked = null;

function chatNodes(text)
{
  const out = document.createDocumentFragment();
  let html = null;
  if (window.marked) try
  {
    if (!chatMarked) chatMarked = new window.marked.Marked({ gfm: true, breaks: true, renderer: { html: function(token) { return /^<br\s*\/?>$/i.test(token.text.trim()) ? '<br>' : escapeHtml(token.text); }, code: function(token) { return '<pre lang="' + escapeHtml((token.lang || '').split(/[\s,{:]/)[0]) + '"><code>' + escapeHtml(token.text) + '</code></pre>'; } } });
    html = chatMarked.parse(text);
  }
  catch (e) { console.log('Message not rendered:', e); }
  if (html === null)
  {
    out.appendChild(document.createTextNode(text));
    return out;
  }
  const body = new DOMParser().parseFromString(html, 'text/html').body;
  sanitizeMarkdownNode(body);
  prepareChatMarkdown(body);
  while (body.firstChild) out.appendChild(body.firstChild);
  return out;
}

function renderChatText(el, text)
{
  el.textContent = '';
  if (text) el.appendChild(chatNodes(text));
}

function prepareChatMarkdown(root)
{
  const doc = root.ownerDocument;
  Array.from(root.querySelectorAll('img, video, audio')).forEach(function(el)
  {
    const src = el.getAttribute('src') || '';
    const own = src && !markdownUrlScheme(src) && src.indexOf('//') !== 0 ? resolveToolPath(decodeLink(src)) : null;
    if (own && el.localName === 'img' && isImageFile(own))
    {
      el.setAttribute('src', imageUrlFor(own));
      el.setAttribute('loading', 'lazy');
      el.className = 'chat-image-thumb';
      el.setAttribute('data-chat-file', own);
      return;
    }
    const link = doc.createElement('a');
    link.setAttribute('href', src);
    link.textContent = '🖼 ' + (el.getAttribute('alt') || src || 'picture');
    el.parentNode.replaceChild(link, el);
  });
  Array.from(root.querySelectorAll('a[href]')).forEach(function(a)
  {
    const href = a.getAttribute('href').trim();
    const scheme = markdownUrlScheme(href);
    if (scheme === 'http' || scheme === 'https' || scheme === 'mailto' || scheme === 'tel')
    {
      a.setAttribute('target', '_blank');
      a.setAttribute('rel', 'noopener noreferrer');
      a.setAttribute('title', href);
      return;
    }
    a.removeAttribute('href');
    if (scheme || href.indexOf('//') === 0 || href.charAt(0) === '#' || !window.workingDir) return;
    a.setAttribute('href', '#');
    a.setAttribute('data-chat-file', resolveToolPath(decodeLink(href.split(/[?#]/)[0])));
  });
  Array.from(root.querySelectorAll('table')).forEach(function(table)
  {
    const box = doc.createElement('div');
    box.className = 'chat-table';
    table.parentNode.replaceChild(box, table);
    box.appendChild(table);
  });
  Array.from(root.querySelectorAll('pre')).forEach(function(pre)
  {
    const code = pre.querySelector('code');
    const text = (code || pre).textContent.replace(/\n$/, '');
    const lang = pre.getAttribute('lang') || '';
    const box = doc.createElement('div');
    box.className = 'code-block-wrapper';
    const head = doc.createElement('div');
    head.className = 'code-header';
    const label = doc.createElement('span');
    label.textContent = lang || 'code';
    head.appendChild(label);
    [['code-copy', 'Copy'], ['code-insert', 'Insert']].forEach(function(b)
    {
      const button = doc.createElement('button');
      button.setAttribute('type', 'button');
      button.className = b[0];
      button.textContent = b[1];
      if (b[0] === 'code-insert') button.setAttribute('title', 'Put it into the open file, at the cursor');
      head.appendChild(button);
    });
    const show = doc.createElement('pre');
    show.className = 'cm-s-aether';
    const name = lang.toLowerCase();
    const key = languageKey('x.' + (CHAT_CODE_NAMES[name] || name)) || languageKey(CHAT_CODE_NAMES[name] || name);
    const mode = key && window.CodeMirror && EDITOR_LANGUAGES[key] !== 'prose' ? knownMode(EDITOR_LANGUAGES[key]) : null;
    if (key && EDITOR_LANGUAGES[key] !== 'text/plain' && EDITOR_LANGUAGES[key] !== 'prose' && !mode) loadLanguages(function() {});
    if (mode && CodeMirror.runMode && text.length < CHAT_HIGHLIGHT_LIMIT) CodeMirror.runMode(text, mode, function(token, style)
    {
      if (!style)
      {
        show.appendChild(doc.createTextNode(token));
        return;
      }
      const span = doc.createElement('span');
      span.className = 'cm-' + style.replace(/ +/g, ' cm-');
      span.textContent = token;
      show.appendChild(span);
    });
    else show.textContent = text;
    box.appendChild(head);
    box.appendChild(show);
    pre.parentNode.replaceChild(box, pre);
  });
}

function decodeLink(href)
{
  try { return decodeURIComponent(href); } catch (e) { return href; }
}

// Clicks inside messages: files of the project, and the buttons of a code block
function onChatClick(e)
{
  const target = e.target.closest ? e.target.closest('[data-chat-file], .code-copy, .code-insert') : null;
  if (!target) return;
  e.preventDefault();
  if (target.dataset.chatFile)
  {
    openFileInEditor(target.dataset.chatFile);
    return;
  }
  const code = target.closest('.code-block-wrapper').querySelector('pre').textContent;
  if (target.classList.contains('code-insert')) insertAtCursor(code, 'cursor');
  else navigator.clipboard.writeText(code).then(function() { showNotification('Copied to clipboard'); });
}

// An answer that is still being written is drawn a few times a second, less often the longer drawing takes
function drawChatSoon(msg)
{
  if (msg.drawTimer) return;
  msg.drawTimer = setTimeout(function()
  {
    msg.drawTimer = null;
    const began = performance.now();
    const think = msg.querySelector('.thinking-content');
    if (think && msg.dataset.rawThinking) renderChatText(think, msg.dataset.rawThinking);
    const content = msg.querySelector('.msg-content');
    if (content && msg.dataset.raw) renderChatText(content, msg.dataset.raw);
    msg.drawCost = performance.now() - began;
    scrollToBottomIfWatching(document.getElementById('chat-history'));
  }, Math.max(60, Math.min(1500, (msg.drawCost || 0) * 6)));
}

function appendMessage(role, content, thinking, timeStr, model)
{
  const history = document.getElementById('chat-history');
  if (!history) return;
  wasAtBottom = isAtBottom(history);

  const msgDiv = document.createElement('div');
  msgDiv.className = 'msg ' + role;

  const time = timeStr || new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
  const roleName = (role === 'ai' && model) ? model : role.toUpperCase();
  let html = '<div class="msg-meta"><span class="msg-role-time"><span class="msg-role">' + escapeHtml(roleName) + '</span><span class="msg-time">' + time + '</span></span><span class="msg-actions"><button class="reuse-msg-btn" title="Reuse in chat input">↩</button><button class="copy-msg-btn" title="Copy Message">📋</button></span></div>';

  if (thinking)
    html += '<div class="thinking-block collapsed" onclick="this.classList.toggle(\'collapsed\')"><div class="thinking-header" role="button" tabindex="0" onclick="event.stopPropagation(); this.closest(\'.thinking-block\').classList.toggle(\'collapsed\');">Thought Process ▾</div><div class="thinking-content"></div></div>';

  html += '<div class="msg-content"></div>';
  msgDiv.innerHTML = html;
  if (thinking) renderChatText(msgDiv.querySelector('.thinking-content'), thinking);
  renderChatText(msgDiv.querySelector('.msg-content'), content);
  
  // Read at click time: a live-streamed reply starts empty and grows in dataset.raw
  function messageText()
  {
    let text = msgDiv.dataset.raw || content || '';
    if (role === 'user')
    {
      const prefixMatch = text.match(/^\*\*(.*?)\*\*: /);
      if (prefixMatch) text = text.substring(prefixMatch[0].length);
    }
    return text;
  }

  const reuseBtn = msgDiv.querySelector('.reuse-msg-btn');
  if (reuseBtn) reuseBtn.onclick = function(e) { e.stopPropagation(); reuseInChat(messageText()); };

  const copyBtn = msgDiv.querySelector('.copy-msg-btn');
  if (copyBtn)
  {
    copyBtn.onclick = function(e) {
      e.stopPropagation();
      let textToCopy = messageText();
      navigator.clipboard.writeText(textToCopy).then(() => {
        showNotification("Copied to clipboard");
      }).catch(err => {
        console.error('Failed to copy text: ', err);
      });
    };
  }

  history.appendChild(msgDiv);
  scrollToBottomIfWatching(history);
  return msgDiv;
}

function appendToLastMessage(delta, thinking, model)
{
  const history = document.getElementById('chat-history');
  if (!history) return;
  wasAtBottom = isAtBottom(history);

  let lastMsg = history.lastElementChild;
  
  // If we are in variants mode, the last element might be the receiving indicator.
  // We want to append thinking/content to the AI message BEFORE the indicator.
  if (lastMsg && lastMsg.id === 'variants-receiving')
    lastMsg = lastMsg.previousElementSibling;

  // Cards (an approval, a question, a review) look like messages of the AI but hold no text of its own
  if (!lastMsg || !lastMsg.classList.contains('ai') || lastMsg.classList.contains('receiving-toggle') || !lastMsg.querySelector('.msg-content'))
    lastMsg = appendMessage('ai', '', null, null, model);

  if (model)
  {
    const roleEl = lastMsg.querySelector('.msg-role');
    if (roleEl && roleEl.textContent === 'AI') roleEl.textContent = model;
  }

  if (thinking)
  {
    // Check if there's already a thinking block; if not, add one
    var thinkBlock = lastMsg.querySelector('.thinking-block');
    if (!thinkBlock)
    {
      // Insert thinking block after msg-meta
      var meta = lastMsg.querySelector('.msg-meta');
      var thinkDiv = document.createElement('div');
      thinkDiv.className = 'thinking-block collapsed';
      thinkDiv.onclick = function() { this.classList.toggle('collapsed'); };
      var header = document.createElement('div');
      header.className = 'thinking-header';
      header.onclick = function(e) {
        e.stopPropagation();
        header.closest('.thinking-block').classList.toggle('collapsed');
      };
      header.textContent = 'Thought Process ▾';
      usable(header);
      thinkDiv.appendChild(header);
      var content = document.createElement('div');
      content.className = 'thinking-content';
      thinkDiv.appendChild(content);
      if (meta) meta.parentNode.insertBefore(thinkDiv, meta.nextSibling);
      else lastMsg.prepend(thinkDiv);
    }
    var thinkContent = lastMsg.querySelector('.thinking-content');
    if (thinkContent)
    {
      // The server streams thinking incrementally; accumulate the raw text and re-render
      if (!lastMsg.dataset.rawThinking) lastMsg.dataset.rawThinking = "";
      lastMsg.dataset.rawThinking += thinking;
      drawChatSoon(lastMsg);
    }
  }

  if (delta)
  {
    let contentDiv = lastMsg.querySelector('.msg-content');
    if (contentDiv)
    {
      // We buffer the raw markdown content to re-render as HTML correctly
      if (!lastMsg.dataset.raw) lastMsg.dataset.raw = "";
      lastMsg.dataset.raw += delta;
      drawChatSoon(lastMsg);
    }
  }

  scrollToBottomIfWatching(history);
}

// The line in a long chat where the AI's memory begins: what is above it, it knows from this summary only
function appendSummaryCard(text)
{
  const history = document.getElementById('chat-history');
  if (!history) return;
  // After a reload the history has it already when the run tells it once more
  if (Array.from(history.querySelectorAll('.summary-card')).some(function(c) { return c.summary === text; })) return;
  const card = document.createElement('div');
  card.className = 'msg summary-card';
  card.summary = text;
  const head = document.createElement('button');
  head.type = 'button';
  head.className = 'link-btn';
  head.textContent = 'The AI keeps the messages above as a summary. Show it';
  const body = document.createElement('div');
  body.className = 'msg-text hidden';
  renderChatText(body, text);
  head.onclick = function() { body.classList.toggle('hidden'); };
  card.appendChild(head);
  card.appendChild(body);
  history.appendChild(card);
  scrollToBottomIfWatching(history);
}

// The pictures of a message, small; a click opens the file
function appendPictures(msg, paths)
{
  if (!msg || !paths || !paths.length) return;
  const row = document.createElement('div');
  row.className = 'msg-pictures';
  paths.forEach(function(path)
  {
    const img = document.createElement('img');
    img.src = imageUrlFor(path);
    img.alt = pathName(path);
    img.title = 'Open ' + pathName(path);
    img.dataset.chatFile = path;
    row.appendChild(img);
  });
  msg.appendChild(row);
}

function renderChatHistory(history)
{
  const historyEl = document.getElementById('chat-history');
  if (!historyEl) return;
  
  historyEl.textContent = '';
  if (!history || !history.length) historyEl.appendChild(chatStart());
  
  if (history)
  {
    history.forEach(msg => {
      const role = msg.role;
      const content = msg.content;
      const thinking = msg.thinking;
      const timeStr = msg.time ? new Date(msg.time).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }) : "";
      
      if (role === 'tool')
      {
         appendToolResult(msg.tool, msg.log_summary || msg.content, !!msg.error, false, msg.log_action);
      }
      else if (role === 'changes') appendChangesCard(msg);
      else if (role === 'summary') appendSummaryCard(content);
      else if (role === 'command')
      {
         renderCommandEntry(msg, timeStr);
      }
      else if (role === 'assistant' && msg.tool_calls)
      {
         if (content) appendMessage('ai', content, thinking, timeStr, msg.model);
         // Find tool calls and append them
         const calls = msg.tool_calls;
         calls.forEach(c => {
           appendToolCall(c.function.name, c.function.arguments, null);
         });
      }
      else
      {
         appendPictures(appendMessage(role === 'assistant' ? 'ai' : role, content, thinking, timeStr, msg.model), msg.pictures);
      }
    });
  }
  
  chatToEnd();
}

function onChatDone() 
{
}

function renderAiStats(stats)
{
  const history = document.getElementById('chat-history');
  if (!history) return;
  // The last AI message, even when a tool card or the receiving placeholder sits after it
  const aiMsgs = Array.from(history.querySelectorAll('.msg.ai')).filter(function(m) { return m.querySelector('.msg-content'); });
  const lastMsg = aiMsgs.length ? aiMsgs[aiMsgs.length - 1] : null;
  if (!lastMsg) return;
  // A message gets exactly one stats block; a replayed chat_done must not stack another
  if (lastMsg.querySelector('.ai-stats-block')) return;

  const statsDiv = document.createElement('div');
  statsDiv.className = 'ai-stats-block';
  
  const totalTokens = (stats.prompt_eval_count || 0) + (stats.eval_count || 0);
  const genTps = stats.eval_duration > 0 ? (stats.eval_count * 1000000000 / stats.eval_duration).toFixed(2) : 0;

  statsDiv.innerHTML = '<button class="stats-toggle-btn" onclick="this.nextElementSibling.classList.toggle(\'hidden\')">📊 Statistics ▾</button>' +
                       '<div class="stats-content hidden">' +
                       '<div class="stats-item"><span class="stats-label">Total Tokens:</span><span class="stats-value">' + totalTokens + '</span></div>' +
                       '<div class="stats-item"><span class="stats-label">Prompt Tokens:</span><span class="stats-value">' + (stats.prompt_eval_count || 0) + '</span></div>' +
                       '<div class="stats-item"><span class="stats-label">Generated Tokens:</span><span class="stats-value">' + (stats.stats_approx ? '~' : '') + (stats.eval_count || 0) + '</span></div>' +
                       '<div class="stats-item"><span class="stats-label">Generated TPS:</span><span class="stats-value">' + genTps + '</span></div>' +
                       '<div class="stats-item"><span class="stats-label">First Token:</span><span class="stats-value">' + (stats.ttft_ms ? (stats.ttft_ms / 1000).toFixed(2) + 's' : '—') + '</span></div>' +
                       '<div class="stats-item"><span class="stats-label">Total Time:</span><span class="stats-value">' + (stats.total_duration ? (stats.total_duration / 1e9).toFixed(1) + 's' : '—') + '</span></div>' +
                       '</div>';
  
  lastMsg.appendChild(statsDiv);
  scrollToBottomIfWatching(history);
}

function toggleMonitor()
{
  makeRequest('setting', 'action=toggleMonitor', false);
}

function renderMonitor(data)
{
  console.log("DEBUG: renderMonitor received data", data);
  const container = document.getElementById('hw-monitor');
  if (!container) {
    console.warn("DEBUG: hw-monitor container not found");
    return;
  }
  
  if (!data.cpu && !data.gpu) {
    container.innerHTML = '';
    return;
  }

  let html = '';
  if (data.cpu && data.cpu.usage) {
    html += '<div class="hw-section cpu">';
    html += '<div class="hw-graph">';
    data.cpu.usage.forEach(u => {
      html += '<div class="hw-bar" style="height:' + u + '%"></div>';
    });
    html += '</div>';
    if (data.cpu.temp) html += '<div class="hw-stat">' + Math.round(data.cpu.temp) + '°C</div>';
    html += '</div>';
  }

  if (data.gpu) {
    html += '<div class="hw-section gpu">';
    if (data.gpu.usage) {
      html += '<div class="hw-graph">';
      Object.keys(data.gpu.usage).forEach(key => {
        const u = data.gpu.usage[key];
        html += '<div class="hw-bar gpu-bar" style="height:' + Number(u) + '%" title="' + escapeHtml(key) + '"></div>';
      });
      html += '</div>';
    }
    html += '<div class="hw-stats-column">';
    if (data.gpu.temp) html += '<div class="hw-stat">' + Math.round(data.gpu.temp) + '°C</div>';
    if (data.gpu.power) html += '<div class="hw-stat">' + Math.round(data.gpu.power) + 'W</div>';
    html += '</div></div>';
  }

  container.innerHTML = html;
}

// ===== Agentic todo list (todoWrite tool -> todo_update messages) =====

function renderTodoList(todos)
{
  var card = document.getElementById('todo-card');
  var items = document.getElementById('todo-items');
  var progress = document.getElementById('todo-progress');
  if (!card || !items) return;
  todos = todos || [];
  if (todos.length === 0)
  {
    card.classList.add('hidden');
    items.innerHTML = '';
    return;
  }
  card.classList.remove('hidden');
  items.innerHTML = '';
  var done = 0;
  for (var i = 0; i < todos.length; i++)
  {
    var t = todos[i] || {};
    var status = typeof t.status === 'string' ? t.status : 'pending';
    if (status === 'done') done++;
    var div = document.createElement('div');
    // Model-provided text goes through textContent only, never innerHTML
    div.className = 'todo-item todo-' + status.replace(/_/g, '-');
    div.textContent = t.content || '';
    items.appendChild(div);
  }
  if (progress) progress.textContent = done + '/' + todos.length;
}

function toggleTodoCard()
{
  var card = document.getElementById('todo-card');
  if (card) card.classList.toggle('collapsed');
}

// ===== SSH PTY terminal (xterm.js over /socket/terminal) =====

let termWs = null;
let term = null;
let termFit = null;
let termSegments = [];   // last 5 finished command segments {command, output, head, exit}
let termCurSeg = null;
let termInputLine = '';
let termBootSeen = false;
let pendingTerminalOutput = null;
let lastAutoReport = { key: null, time: 0 };

function toggleTerminal()
{
  var drawer = document.getElementById('terminal');
  if (!drawer) return;
  if (drawer.classList.contains('open'))
  {
    drawer.classList.remove('open');
    return;
  }
  if (!window.workingDir || window.workingDir.indexOf('SSH ') !== 0)
  {
    showNotification('Terminal needs an SSH working directory: double-click a project folder on an SSH provider first.', 8000);
    return;
  }
  drawer.classList.add('open');
  if (!term) initTerminal();
  else
  {
    if (!termWs) connectTerminal();
    setTimeout(fitTerminal, 320);
  }
}

function initTerminal()
{
  var body = document.getElementById('term-body');
  if (!body) return;
  if (typeof Terminal === 'undefined')
  {
    var style = document.createElement('link');
    style.rel = 'stylesheet';
    style.href = '/resources/lib/terminal.css';
    document.head.appendChild(style);
    loadLibrary('terminal.js').then(function() { if (!term) initTerminal(); }, function() { showNotification('The terminal could not be loaded.', 5000); });
    return;
  }
  term = new Terminal({ fontSize: 13, cursorBlink: true, theme: { background: '#1e1e1e' } });
  termFit = new FitAddon.FitAddon();
  term.loadAddon(termFit);
  term.open(body);
  // Shell integration: the injected precmd reports "exit;cwd" through OSC 7770 before every prompt
  term.parser.registerOscHandler(7770, function(payload) { onTermBoundary(payload); return true; });
  term.onData(function(d) {
    trackInputLine(d);
    if (termWs && termWs.readyState === WebSocket.OPEN) termWs.send(JSON.stringify({ type: 'data', data: b64FromText(d) }));
  });
  connectTerminal();
  setTimeout(fitTerminal, 320); // after the drawer slide-in transition
  window.addEventListener('resize', fitTerminal);
}

function connectTerminal()
{
  var proto = location.protocol === 'https:' ? 'wss://' : 'ws://';
  termWs = new WebSocket(proto + location.host + '/socket/terminal');
  termWs.onopen = function() {
    termCurSeg = { command: '', output: '', head: null, exit: null };
    termBootSeen = false;
    termWs.send(JSON.stringify({ type: 'start', cols: term.cols, rows: term.rows }));
  };
  termWs.onmessage = function(event) {
    var msg = JSON.parse(event.data);
    if (msg.type === 'data')
    {
      var bytes = bytesFromB64(msg.data);
      term.write(bytes);
      feedSegment(textFromBytes(bytes));
    }
    else if (msg.type === 'error') showNotification('Terminal: ' + msg.message, 8000);
    else if (msg.type === 'exit')
    {
      if (term) term.write('\r\n[session ended]\r\n');
      termWs = null;
    }
  };
  termWs.onclose = function() { termWs = null; };
}

// The login has ended: the shell goes with it, and so does everything it has shown
function closeTerminal()
{
  document.getElementById('terminal').classList.remove('open');
  document.getElementById('term-title').textContent = 'Terminal';
  if (termWs)
  {
    termWs.onmessage = null;
    termWs.onclose = null;
    termWs.close();
  }
  if (term) term.dispose();
  termWs = null;
  term = null;
  termFit = null;
  termSegments = [];
  termCurSeg = null;
  termInputLine = '';
  termBootSeen = false;
  clearTerminalContext();
  document.getElementById('terminal-attach-text').textContent = '';
}

function fitTerminal()
{
  var drawer = document.getElementById('terminal');
  if (!term || !termFit || !drawer || !drawer.classList.contains('open')) return;
  try { termFit.fit(); } catch (e) { return; }
  if (termWs && termWs.readyState === WebSocket.OPEN) termWs.send(JSON.stringify({ type: 'resize', cols: term.cols, rows: term.rows }));
}

// Base64 <-> bytes: PTY data must travel as bytes because chunks can split UTF-8 mid-character
function b64FromText(s)
{
  var bytes = new TextEncoder().encode(s);
  var bin = '';
  for (var i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
  return btoa(bin);
}

function bytesFromB64(b64)
{
  var bin = atob(b64);
  var bytes = new Uint8Array(bin.length);
  for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
  return bytes;
}

function textFromBytes(bytes)
{
  return new TextDecoder('utf-8', { fatal: false }).decode(bytes);
}

// Per-command output capture, hard-capped so cat/ffmpeg floods cannot grow memory:
// keep the first 2KB once, then a rolling last 8KB
function feedSegment(text)
{
  if (!termCurSeg) termCurSeg = { command: '', output: '', head: null, exit: null };
  var seg = termCurSeg;
  seg.output += text;
  if (seg.output.length > 10240)
  {
    if (!seg.head) seg.head = seg.output.substring(0, 2048);
    seg.output = seg.output.substring(seg.output.length - 8192);
  }
}

function segmentText(seg)
{
  if (!seg) return '';
  return seg.head ? seg.head + '\n[... output truncated ...]\n' + seg.output : seg.output;
}

// Best-effort echo of what the user typed (history recall and multi-line editing are not tracked;
// the PTY echo inside the captured output covers those cases for the AI)
function trackInputLine(d)
{
  for (var i = 0; i < d.length; i++)
  {
    var c = d[i];
    if (c === '\r' || c === '\n')
    {
      if (termCurSeg && termInputLine.trim() !== '') termCurSeg.command = termInputLine.trim();
      termInputLine = '';
    }
    else if (c === '\x7f') termInputLine = termInputLine.substring(0, termInputLine.length - 1);
    else if (c >= ' ') termInputLine += c;
  }
}

// OSC 7770 fires right before each prompt: close the current segment and check for failures
function onTermBoundary(payload)
{
  var sep = payload.indexOf(';');
  var exit = parseInt(sep === -1 ? payload : payload.substring(0, sep), 10);
  var cwd = sep === -1 ? '' : payload.substring(sep + 1);
  var title = document.getElementById('term-title');
  if (title && cwd) title.textContent = cwd;

  // The first boundary belongs to the bootstrap line itself: start segmenting from here
  if (!termBootSeen)
  {
    termBootSeen = true;
    termCurSeg = { command: '', output: '', head: null, exit: null };
    return;
  }

  var seg = termCurSeg;
  seg.exit = isNaN(exit) ? null : exit;
  termSegments.push(seg);
  if (termSegments.length > 5) termSegments.shift();
  termCurSeg = { command: '', output: '', head: null, exit: null };

  maybeReportTerminalError(seg);
}

// Auto-diagnosis on failed commands: transparent — it goes through the normal chat as a visible message
function maybeReportTerminalError(seg)
{
  if (seg.exit === null || seg.exit === 0) return;
  var monitor = document.getElementById('term-ai-monitor');
  if (!monitor || !monitor.checked) return;
  if (window.aiWorking) return;
  var text = segmentText(seg);
  if (text.trim() === '') return;
  var key = (seg.command || '') + '#' + seg.exit;
  if (lastAutoReport.key === key && Date.now() - lastAutoReport.time < 60000) return;
  lastAutoReport = { key: key, time: Date.now() };

  pendingTerminalOutput = text;
  sendChatMessage('The terminal command ' + (seg.command ? '`' + seg.command + '`' : '(see attached output)') + ' failed with exit code ' + seg.exit + '. Diagnose the failure and propose a concrete fix.');
}

// "Attach to chat": capped output of the last finished command rides along with the next message
function attachTerminalContext()
{
  var seg = termSegments.length > 0 ? termSegments[termSegments.length - 1] : termCurSeg;
  var text = segmentText(seg);
  if (!text || text.trim() === '')
  {
    showNotification('No terminal output to attach yet.', 5000);
    return;
  }
  pendingTerminalOutput = text;
  var chip = document.getElementById('terminal-attach-chip');
  var chipText = document.getElementById('terminal-attach-text');
  if (chipText) chipText.textContent = text.length > 300 ? '…' + text.substring(text.length - 300) : text;
  if (chip) chip.classList.remove('hidden');
}

function clearTerminalContext()
{
  pendingTerminalOutput = null;
  var chip = document.getElementById('terminal-attach-chip');
  if (chip) chip.classList.add('hidden');
}

// ===== Image viewer: a layered canvas backed by "<image>.layers.json" =====
// A layer is drawn exactly as ImageWorker.compose draws it on the server: translate to (x, y),
// rotate, scale, then the image centred on that point. Keep the two in step, or the AI edits a
// picture that differs from what the user sees.
const IMAGE_SERVER_READABLE = ['png', 'jpg', 'jpeg', 'gif', 'bmp'];
const IMAGE_HANDLE_RADIUS = 18;
let imgUrl = null;            // full path of the open image
let imgDoc = null;            // { version, width, height, layers: [{ id, name, src | url, x, y, scale, rotation, opacity, visible }] }
let imgCache = {};            // layer file path -> loaded HTMLImageElement (null when it failed to load)
let imgSelectedId = null;
let imgView = { scale: 1, ox: 0, oy: 0 };
let imgDrag = null;
let imgSaveTimer = null;
let imgSaving = false;
let imgSaveWaiters = [];
let imgSaveQueue = []; // { url, doc }
let imgSavingUrl = null;
let imgMarks = {};     // by picture: length and hash of its layer file as this page knows it, '' for none
let imgViewerReady = false;
let imgChecker = null;
// 'view': one finger or the mouse pans the picture; 'edit': it moves, scales and rotates layers.
// Two fingers always zoom and pan, in both modes.
let imgMode = 'view';
let imgPointers = {};
let imgPinch = null;
let imgLastTap = null;

// ".." is resolved here and never above the storage. Left to the browser, "/image/a/../../tree/b" would be another command:
// a picture whose layers name such a file could change the folder the AI works in
function encodePath(path)
{
  const parts = [];
  path.split('/').forEach(function(part)
  {
    if (part === '..')
    {
      if (parts.length > 1) parts.pop();
    }
    else if (part !== '.') parts.push(encodeURIComponent(part));
  });
  return parts.join('/');
}

function imageUrlFor(path)
{
  return '/image/' + encodePath(path);
}

function pathDir(path)
{
  const i = path.lastIndexOf('/');
  return i === -1 ? '' : path.substring(0, i);
}

function pathName(path)
{
  const i = path.lastIndexOf('/');
  return i === -1 ? path : path.substring(i + 1);
}

function pathExt(path)
{
  const n = pathName(path);
  const i = n.lastIndexOf('.');
  return i === -1 ? '' : n.substring(i + 1).toLowerCase();
}

function siblingPath(of, rel)
{
  return (pathDir(of) ? pathDir(of) + '/' : '') + rel;
}

// A layer names its file relative to the image's folder ("src") or by full path ("url")
function layerFilePath(layer, baseUrl)
{
  return layer.url ? layer.url : siblingPath(baseUrl || imgUrl, layer.src);
}

function fileTimestamp()
{
  const d = new Date();
  const p = function(n) { return String(n).padStart(2, '0'); };
  return d.getFullYear() + p(d.getMonth() + 1) + p(d.getDate()) + '-' + p(d.getHours()) + p(d.getMinutes()) + p(d.getSeconds());
}

function selectedLayer()
{
  if (!imgDoc || !imgSelectedId) return null;
  for (var i = 0; i < imgDoc.layers.length; i++) if (imgDoc.layers[i].id === imgSelectedId) return imgDoc.layers[i];
  return null;
}

// Called by read.jsp when the opened file is an image; the buffer holds its layer file, or nothing
function openImageViewer(url)
{
  const buffer = document.getElementById('file-content-buffer');
  const raw = buffer ? buffer.value : '';
  if (buffer) buffer.value = '';
  if (url !== currentFileUrl) return; // the user has gone on to another file
  // Its last change is still on the way: what has been read here may be from before that
  if (imgSaving && imgSavingUrl === url)
  {
    flushImageSave(function() { if (url === currentFileUrl) openFile(url); });
    return;
  }
  ensureImageViewer();
  const openedFor = currentFileUrl;
  imgMarks[url] = raw ? imageMark(raw) : '';
  imgUrl = openedFor;
  imgCache = {};
  imgSelectedId = null;
  imgDoc = null;
  renderImageCanvas();
  showView('image');

  if (raw && raw.trim())
  {
    try { imgDoc = JSON.parse(raw); } catch (e) { showNotification('Layer file unreadable, showing the image alone'); }
  }
  if (imgDoc && Array.isArray(imgDoc.layers))
  {
    loadLayerImages(function() { if (imgUrl === openedFor) { imageZoom(0); renderLayerPanel(); } });
    return;
  }

  // Never layered: the image itself is the only layer, at its natural size
  imgDoc = null;
  const img = new Image();
  img.onload = function()
  {
    if (imgUrl !== openedFor) return;
    imgCache[openedFor] = img;
    const w = img.naturalWidth || 512;
    const h = img.naturalHeight || 512;
    imgDoc = { version: 1, width: w, height: h, layers: [{ id: 'base', name: pathName(openedFor), src: pathName(openedFor), x: w / 2, y: h / 2, scale: 1, rotation: 0, opacity: 1, visible: true }] };
    imageZoom(0);
    renderLayerPanel();
  };
  img.onerror = function() { if (imgUrl === openedFor) showNotification('Cannot display ' + pathName(openedFor)); };
  img.src = imageUrlFor(openedFor);
}

function loadLayerImages(done)
{
  const pending = imgDoc.layers.filter(function(l) { return !(layerFilePath(l) in imgCache); });
  if (pending.length === 0) { done(); return; }
  let left = pending.length;
  pending.forEach(function(layer)
  {
    const path = layerFilePath(layer);
    const img = new Image();
    img.onload = function() { imgCache[path] = img; if (--left === 0) done(); };
    img.onerror = function() { imgCache[path] = null; if (--left === 0) done(); };
    img.src = imageUrlFor(path);
  });
}

// Pointer, wheel and resize wiring, attached once
function ensureImageViewer()
{
  if (imgViewerReady) return;
  const canvas = document.getElementById('image-canvas');
  const stage = document.getElementById('image-stage');
  if (!canvas || !stage) return;
  imgViewerReady = true;
  canvas.addEventListener('pointerdown', onImagePointerDown);
  canvas.addEventListener('pointermove', onImagePointerMove);
  canvas.addEventListener('pointerup', onImagePointerUp);
  canvas.addEventListener('pointercancel', onImagePointerUp);
  canvas.addEventListener('wheel', function(e)
  {
    if (!imgDoc) return;
    e.preventDefault();
    const rect = canvas.getBoundingClientRect();
    // A trackpad pinch arrives as a wheel event with ctrlKey and small steps: follow it smoothly
    const factor = e.ctrlKey ? Math.exp(-e.deltaY * 0.01) : (e.deltaY < 0 ? 1.1 : 1 / 1.1);
    zoomImageAt(e.clientX - rect.left, e.clientY - rect.top, factor);
    renderImageCanvas();
  }, { passive: false });
  // Safari on a Mac reports a trackpad pinch as gesture events instead; on a phone the pointers handle it
  let gestureScale = 1;
  canvas.addEventListener('gesturestart', function(e) { e.preventDefault(); gestureScale = 1; });
  canvas.addEventListener('gesturechange', function(e)
  {
    e.preventDefault();
    if (!imgDoc || Object.keys(imgPointers).length > 0) return;
    const rect = canvas.getBoundingClientRect();
    zoomImageAt(e.clientX - rect.left, e.clientY - rect.top, e.scale / gestureScale);
    gestureScale = e.scale;
    renderImageCanvas();
  });
  updateImageModeButton();
  if (window.ResizeObserver) new ResizeObserver(function() { renderImageCanvas(); }).observe(stage);
}

function screenToDoc(sx, sy)
{
  return { x: (sx - imgView.ox) / imgView.scale, y: (sy - imgView.oy) / imgView.scale };
}

function docToScreen(x, y)
{
  return { x: imgView.ox + x * imgView.scale, y: imgView.oy + y * imgView.scale };
}

function zoomImageAt(sx, sy, factor)
{
  const p = screenToDoc(sx, sy);
  imgView.scale = Math.max(0.02, Math.min(32, imgView.scale * factor));
  imgView.ox = sx - p.x * imgView.scale;
  imgView.oy = sy - p.y * imgView.scale;
}

// dir 0 fits the canvas into the pane; +1 / -1 zoom around the pane centre
function imageZoom(dir)
{
  const stage = document.getElementById('image-stage');
  if (!stage || !imgDoc) return;
  if (dir === 0)
  {
    const pad = 16;
    const s = Math.min((stage.clientWidth - pad * 2) / imgDoc.width, (stage.clientHeight - pad * 2) / imgDoc.height);
    imgView.scale = s > 0 ? s : 1;
    imgView.ox = (stage.clientWidth - imgDoc.width * imgView.scale) / 2;
    imgView.oy = (stage.clientHeight - imgDoc.height * imgView.scale) / 2;
  }
  else zoomImageAt(stage.clientWidth / 2, stage.clientHeight / 2, dir > 0 ? 1.25 : 0.8);
  renderImageCanvas();
}

// Corner and rotation-knob positions of a layer, in document coordinates
function layerGeometry(layer)
{
  const img = imgCache[layerFilePath(layer)];
  if (!img) return null;
  const s = layer.scale || 1;
  const r = (layer.rotation || 0) * Math.PI / 180;
  const hw = img.naturalWidth * s / 2;
  const hh = img.naturalHeight * s / 2;
  const cos = Math.cos(r);
  const sin = Math.sin(r);
  const pt = function(dx, dy) { return { x: layer.x + dx * cos - dy * sin, y: layer.y + dx * sin + dy * cos }; };
  return { corners: [pt(-hw, -hh), pt(hw, -hh), pt(hw, hh), pt(-hw, hh)], topMid: pt(0, -hh), cos: cos, sin: sin, hw: hw, hh: hh };
}

function rotateKnob(g)
{
  const top = docToScreen(g.topMid.x, g.topMid.y);
  return { x: top.x + g.sin * 28, y: top.y - g.cos * 28 };
}

function drawLayer(ctx, layer, alphaFactor)
{
  const img = imgCache[layerFilePath(layer)];
  if (!img || layer.visible === false) return;
  ctx.save();
  ctx.globalAlpha = (layer.opacity == null ? 1 : layer.opacity) * alphaFactor;
  ctx.translate(layer.x, layer.y);
  ctx.rotate((layer.rotation || 0) * Math.PI / 180);
  ctx.scale(layer.scale || 1, layer.scale || 1);
  ctx.drawImage(img, -img.naturalWidth / 2, -img.naturalHeight / 2);
  ctx.restore();
}

function renderImageCanvas()
{
  const stage = document.getElementById('image-stage');
  const canvas = document.getElementById('image-canvas');
  if (!stage || !canvas) return;
  const dpr = window.devicePixelRatio || 1;
  const cw = stage.clientWidth;
  const ch = stage.clientHeight;
  if (cw === 0 || ch === 0) return;
  if (canvas.width !== Math.round(cw * dpr) || canvas.height !== Math.round(ch * dpr))
  {
    canvas.width = Math.round(cw * dpr);
    canvas.height = Math.round(ch * dpr);
    canvas.style.width = cw + 'px';
    canvas.style.height = ch + 'px';
  }
  const ctx = canvas.getContext('2d');
  ctx.setTransform(1, 0, 0, 1, 0, 0);
  ctx.clearRect(0, 0, canvas.width, canvas.height);
  if (!imgDoc) return;

  ctx.setTransform(dpr * imgView.scale, 0, 0, dpr * imgView.scale, dpr * imgView.ox, dpr * imgView.oy);
  // Checkerboard shows transparency, the way the result will be stored
  if (!imgChecker)
  {
    const c = document.createElement('canvas');
    c.width = 16;
    c.height = 16;
    const cc = c.getContext('2d');
    cc.fillStyle = '#d9d9d9';
    cc.fillRect(0, 0, 16, 16);
    cc.fillStyle = '#f4f4f4';
    cc.fillRect(0, 0, 8, 8);
    cc.fillRect(8, 8, 8, 8);
    imgChecker = ctx.createPattern(c, 'repeat');
  }
  ctx.fillStyle = imgChecker;
  ctx.fillRect(0, 0, imgDoc.width, imgDoc.height);
  // Parts outside the canvas are cut from the result: show them faintly so a layer can still be found
  imgDoc.layers.forEach(function(l) { drawLayer(ctx, l, 0.25); });
  ctx.save();
  ctx.beginPath();
  ctx.rect(0, 0, imgDoc.width, imgDoc.height);
  ctx.clip();
  ctx.clearRect(0, 0, imgDoc.width, imgDoc.height);
  ctx.fillStyle = imgChecker;
  ctx.fillRect(0, 0, imgDoc.width, imgDoc.height);
  imgDoc.layers.forEach(function(l) { drawLayer(ctx, l, 1); });
  ctx.restore();

  // Selection frame and handles in screen pixels, so they keep their size at any zoom
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  const sel = imgMode === 'edit' ? selectedLayer() : null;
  const g = sel ? layerGeometry(sel) : null;
  if (g)
  {
    const pts = g.corners.map(function(p) { return docToScreen(p.x, p.y); });
    const knob = rotateKnob(g);
    const top = docToScreen(g.topMid.x, g.topMid.y);
    ctx.strokeStyle = '#2563eb';
    ctx.lineWidth = 1.5;
    ctx.beginPath();
    ctx.moveTo(pts[0].x, pts[0].y);
    for (var i = 1; i < 4; i++) ctx.lineTo(pts[i].x, pts[i].y);
    ctx.closePath();
    ctx.moveTo(top.x, top.y);
    ctx.lineTo(knob.x, knob.y);
    ctx.stroke();
    ctx.fillStyle = '#ffffff';
    pts.forEach(function(p) { ctx.fillRect(p.x - 5, p.y - 5, 10, 10); ctx.strokeRect(p.x - 5, p.y - 5, 10, 10); });
    ctx.beginPath();
    ctx.arc(knob.x, knob.y, 6, 0, Math.PI * 2);
    ctx.fill();
    ctx.stroke();
  }
  updateImageInfo();
}

function updateImageInfo()
{
  const info = document.getElementById('image-info');
  if (info && imgDoc) info.textContent = imgDoc.width + '×' + imgDoc.height + ' · ' + imgDoc.layers.length + (imgDoc.layers.length === 1 ? ' layer' : ' layers') + ' · ' + Math.round(imgView.scale * 100) + '%';
}

function layerContains(layer, p)
{
  const g = layerGeometry(layer);
  if (!g) return false;
  const dx = p.x - layer.x;
  const dy = p.y - layer.y;
  const lx = dx * g.cos + dy * g.sin;
  const ly = -dx * g.sin + dy * g.cos;
  return Math.abs(lx) <= g.hw && Math.abs(ly) <= g.hh;
}

// Handles of the selected layer first, then the topmost visible layer under the point, else panning
function imageHitTest(sx, sy)
{
  const sel = selectedLayer();
  const g = sel ? layerGeometry(sel) : null;
  if (g)
  {
    const knob = rotateKnob(g);
    if (Math.hypot(sx - knob.x, sy - knob.y) <= IMAGE_HANDLE_RADIUS) return { mode: 'rotate', layer: sel };
    for (var i = 0; i < 4; i++)
    {
      const c = docToScreen(g.corners[i].x, g.corners[i].y);
      if (Math.hypot(sx - c.x, sy - c.y) <= IMAGE_HANDLE_RADIUS) return { mode: 'scale', layer: sel };
    }
  }
  const p = screenToDoc(sx, sy);
  for (var j = imgDoc.layers.length - 1; j >= 0; j--)
  {
    const l = imgDoc.layers[j];
    if (l.visible !== false && layerContains(l, p)) return { mode: 'move', layer: l };
  }
  return { mode: 'pan', layer: null };
}

function setImageMode(mode)
{
  imgMode = mode;
  if (mode === 'view') imgSelectedId = null;
  updateImageModeButton();
  renderImageCanvas();
  renderLayerPanel();
}

function updateImageModeButton()
{
  const btn = document.getElementById('image-mode-btn');
  if (!btn) return;
  btn.textContent = imgMode === 'view' ? '✋ View' : '✥ Edit';
  btn.title = imgMode === 'view' ? 'Dragging pans the picture. Tap to move, scale and rotate layers instead' : 'Dragging moves, scales and rotates layers. Tap to pan the picture instead';
  btn.classList.toggle('active', imgMode === 'edit');
}

// Two pointers on the canvas: zoom by the change in their distance and pan with their midpoint
function startImagePinch(rect)
{
  const ids = Object.keys(imgPointers);
  const a = imgPointers[ids[0]];
  const b = imgPointers[ids[1]];
  const mx = (a.x + b.x) / 2 - rect.left;
  const my = (a.y + b.y) / 2 - rect.top;
  // A layer the first finger had started to drag goes back where it was
  if (imgDrag && imgDrag.changed)
  {
    const sel = selectedLayer();
    if (sel)
    {
      sel.x = imgDrag.x;
      sel.y = imgDrag.y;
      sel.scale = imgDrag.scale;
      sel.rotation = imgDrag.rotation;
    }
  }
  imgDrag = null;
  imgPinch = { dist: Math.max(1, Math.hypot(a.x - b.x, a.y - b.y)), doc: screenToDoc(mx, my), scale: imgView.scale };
}

function moveImagePinch(rect)
{
  const ids = Object.keys(imgPointers);
  if (ids.length < 2) return;
  const a = imgPointers[ids[0]];
  const b = imgPointers[ids[1]];
  const mx = (a.x + b.x) / 2 - rect.left;
  const my = (a.y + b.y) / 2 - rect.top;
  const dist = Math.max(1, Math.hypot(a.x - b.x, a.y - b.y));
  imgView.scale = Math.max(0.02, Math.min(32, imgPinch.scale * dist / imgPinch.dist));
  imgView.ox = mx - imgPinch.doc.x * imgView.scale;
  imgView.oy = my - imgPinch.doc.y * imgView.scale;
  renderImageCanvas();
}

// Double tap toggles between fitting the pane and 100% around the tapped point
function imageDoubleTap(e, sx, sy)
{
  const now = Date.now();
  const last = imgLastTap;
  imgLastTap = { t: now, x: e.clientX, y: e.clientY };
  if (!last || now - last.t > 300 || Math.hypot(e.clientX - last.x, e.clientY - last.y) > 30) return false;
  imgLastTap = null;
  const stage = document.getElementById('image-stage');
  const fit = Math.min((stage.clientWidth - 32) / imgDoc.width, (stage.clientHeight - 32) / imgDoc.height);
  if (imgView.scale < 0.99 || imgView.scale > 1.01) zoomImageAt(sx, sy, 1 / imgView.scale);
  else if (fit < 0.99 || fit > 1.01)
  {
    imageZoom(0);
    return true;
  }
  renderImageCanvas();
  return true;
}

function onImagePointerDown(e)
{
  if (!imgDoc) return;
  const canvas = e.currentTarget;
  const rect = canvas.getBoundingClientRect();
  const sx = e.clientX - rect.left;
  const sy = e.clientY - rect.top;
  imgPointers[e.pointerId] = { x: e.clientX, y: e.clientY };
  canvas.setPointerCapture(e.pointerId);
  e.preventDefault();
  if (Object.keys(imgPointers).length >= 2)
  {
    startImagePinch(rect);
    return;
  }
  if (e.pointerType !== 'mouse' && imageDoubleTap(e, sx, sy))
  {
    imgDrag = null;
    return;
  }
  if (imgMode === 'view')
  {
    imgDrag = { mode: 'pan', sx: sx, sy: sy, ox: imgView.ox, oy: imgView.oy, changed: false };
    return;
  }
  const hit = imageHitTest(sx, sy);
  imgSelectedId = hit.layer ? hit.layer.id : null;
  const l = hit.layer;
  imgDrag = { mode: hit.mode, sx: sx, sy: sy, x: l ? l.x : 0, y: l ? l.y : 0, scale: l ? (l.scale || 1) : 1, rotation: l ? (l.rotation || 0) : 0, ox: imgView.ox, oy: imgView.oy, changed: false };
  renderImageCanvas();
  renderLayerPanel();
}

function onImagePointerMove(e)
{
  if (imgPointers[e.pointerId]) imgPointers[e.pointerId] = { x: e.clientX, y: e.clientY };
  if (imgPinch)
  {
    moveImagePinch(e.currentTarget.getBoundingClientRect());
    return;
  }
  if (!imgDrag) return;
  const rect = e.currentTarget.getBoundingClientRect();
  const sx = e.clientX - rect.left;
  const sy = e.clientY - rect.top;
  const sel = selectedLayer();
  if (imgDrag.mode === 'pan')
  {
    imgView.ox = imgDrag.ox + (sx - imgDrag.sx);
    imgView.oy = imgDrag.oy + (sy - imgDrag.sy);
  }
  else if (sel && imgDrag.mode === 'move')
  {
    sel.x = imgDrag.x + (sx - imgDrag.sx) / imgView.scale;
    sel.y = imgDrag.y + (sy - imgDrag.sy) / imgView.scale;
    imgDrag.changed = true;
  }
  else if (sel && imgDrag.mode === 'scale')
  {
    const c = docToScreen(imgDrag.x, imgDrag.y);
    const d0 = Math.hypot(imgDrag.sx - c.x, imgDrag.sy - c.y);
    const d1 = Math.hypot(sx - c.x, sy - c.y);
    if (d0 > 0) sel.scale = Math.max(0.02, imgDrag.scale * d1 / d0);
    imgDrag.changed = true;
  }
  else if (sel && imgDrag.mode === 'rotate')
  {
    const c = docToScreen(imgDrag.x, imgDrag.y);
    const a0 = Math.atan2(imgDrag.sy - c.y, imgDrag.sx - c.x);
    const a1 = Math.atan2(sy - c.y, sx - c.x);
    let deg = imgDrag.rotation + (a1 - a0) * 180 / Math.PI;
    if (e.shiftKey) deg = Math.round(deg / 15) * 15;
    deg = ((deg + 180) % 360 + 360) % 360 - 180;
    sel.rotation = deg;
    imgDrag.changed = true;
  }
  renderImageCanvas();
}

function onImagePointerUp(e)
{
  delete imgPointers[e.pointerId];
  // After a pinch the remaining finger does nothing until it lifts, so the picture does not jump
  if (imgPinch)
  {
    if (Object.keys(imgPointers).length < 2) imgPinch = null;
    imgDrag = null;
    return;
  }
  if (!imgDrag) return;
  if (imgDrag.changed) scheduleImageSave();
  imgDrag = null;
  renderLayerPanel();
}

// Layer list, top layer first
function renderLayerPanel()
{
  const panel = document.getElementById('layer-panel');
  if (!panel) return;
  panel.innerHTML = '';
  if (!imgDoc) return;
  const count = imgDoc.layers.length;
  for (let i = count - 1; i >= 0; i--)
  {
    const layer = imgDoc.layers[i];
    const row = document.createElement('div');
    row.className = 'layer-row' + (layer.id === imgSelectedId ? ' selected' : '') + (layer.visible === false ? ' layer-off' : '');

    const eye = document.createElement('button');
    eye.className = 'layer-btn';
    eye.textContent = layer.visible === false ? '◌' : '👁';
    eye.title = layer.visible === false ? 'Show layer' : 'Hide layer';
    eye.onclick = function(e) { e.stopPropagation(); layer.visible = layer.visible === false; afterLayerChange(); };

    const name = document.createElement('span');
    name.className = 'layer-name';
    name.textContent = (imgCache[layerFilePath(layer)] === null ? '⚠ ' : '') + (layer.name || layer.src);
    name.title = layerFilePath(layer);

    const up = document.createElement('button');
    up.className = 'layer-btn';
    up.textContent = '▲';
    up.title = 'Move up';
    up.disabled = i === count - 1;
    up.onclick = function(e) { e.stopPropagation(); swapLayers(i, i + 1); };

    const down = document.createElement('button');
    down.className = 'layer-btn';
    down.textContent = '▼';
    down.title = 'Move down';
    down.disabled = i === 0;
    down.onclick = function(e) { e.stopPropagation(); swapLayers(i, i - 1); };

    const del = document.createElement('button');
    del.className = 'layer-btn';
    del.textContent = '✕';
    del.title = 'Remove layer';
    del.disabled = count === 1;
    del.onclick = function(e)
    {
      e.stopPropagation();
      showConfirm('Remove layer "' + (layer.name || layer.src) + '" from this image? Its file stays on disk.', function()
      {
        imgDoc.layers = imgDoc.layers.filter(function(l) { return l !== layer; });
        if (imgSelectedId === layer.id) imgSelectedId = null;
        afterLayerChange();
      }, 'Remove');
    };

    row.onclick = function() { imgSelectedId = layer.id; setImageMode('edit'); };
    row.appendChild(eye);
    row.appendChild(name);
    row.appendChild(up);
    row.appendChild(down);
    row.appendChild(del);
    panel.appendChild(row);
  }
}

function swapLayers(a, b)
{
  const t = imgDoc.layers[a];
  imgDoc.layers[a] = imgDoc.layers[b];
  imgDoc.layers[b] = t;
  afterLayerChange();
}

function afterLayerChange()
{
  renderImageCanvas();
  renderLayerPanel();
  scheduleImageSave();
}

function addLayerObject(props, img)
{
  const scale = Math.min(1, imgDoc.width / img.naturalWidth, imgDoc.height / img.naturalHeight);
  const layer = Object.assign({ id: 'l' + Date.now(), x: imgDoc.width / 2, y: imgDoc.height / 2, scale: scale, rotation: 0, opacity: 1, visible: true }, props);
  imgDoc.layers.push(layer);
  imgSelectedId = layer.id;
  afterLayerChange();
}

// Tree menu "Add as Layer": a sibling is referenced by name, anything else by its full path
function addLayerFromPath(path, name)
{
  if (!imgDoc || !imgUrl) return;
  const img = new Image();
  img.onload = function()
  {
    imgCache[path] = img;
    if (pathDir(path) === pathDir(imgUrl)) addLayerObject({ src: pathName(path), name: name }, img);
    else addLayerObject({ url: path, src: pathName(path), name: name }, img);
  };
  img.onerror = function() { showNotification('Cannot load ' + name); };
  img.src = imageUrlFor(path);
}

function imageToPngBlob(img, callback)
{
  const c = document.createElement('canvas');
  c.width = img.naturalWidth || 512;
  c.height = img.naturalHeight || 512;
  c.getContext('2d').drawImage(img, 0, 0, c.width, c.height);
  c.toBlob(callback, 'image/png');
}

// "+ Layer": a picture from this device, stored as PNG in "<image>.layers/"
function uploadLayerFile(input)
{
  const file = input.files && input.files[0];
  input.value = '';
  if (!file || !imgDoc || !imgUrl) return;
  const baseUrl = imgUrl;
  const objectUrl = URL.createObjectURL(file);
  const img = new Image();
  img.onload = function()
  {
    URL.revokeObjectURL(objectUrl);
    imageToPngBlob(img, function(blob)
    {
      const stem = file.name.replace(/\.[^.]+$/, '').replace(/[^A-Za-z0-9._-]+/g, '-') || 'layer';
      const rel = pathName(baseUrl) + '.layers/' + stem + '-' + fileTimestamp() + '.png';
      const target = siblingPath(baseUrl, rel);
      uploadBytes(target, blob, 'layer.png', function(ok)
      {
        if (!ok || imgUrl !== baseUrl) return;
        imgCache[target] = img;
        addLayerObject({ src: rel, name: file.name }, img);
        refreshTreeExplorer();
      });
    });
  };
  img.onerror = function() { URL.revokeObjectURL(objectUrl); showNotification('Cannot read ' + file.name); };
  img.src = objectUrl;
}

// "Merge ⇩": every visible layer flattened into one new PNG; the layers themselves stay as they are
function mergeLayers()
{
  if (!imgDoc || !imgUrl) return;
  const baseUrl = imgUrl;
  const c = document.createElement('canvas');
  c.width = imgDoc.width;
  c.height = imgDoc.height;
  const ctx = c.getContext('2d');
  imgDoc.layers.forEach(function(l) { drawLayer(ctx, l, 1); });
  c.toBlob(function(blob)
  {
    const target = siblingPath(baseUrl, pathName(baseUrl).replace(/\.[^.]+$/, '') + '-merged-' + fileTimestamp() + '.png');
    uploadBytes(target, blob, 'merged.png', function(ok)
    {
      if (!ok) return;
      showNotification('Saved ' + pathName(target));
      refreshTreeExplorer();
    });
  }, 'image/png');
}

// Multipart upload to the imagesave command; the callback receives true on success, and the server's word for it.
// mark: only when the file still is what this names (imageMark)
function uploadBytes(path, blob, filename, callback, mark)
{
  const form = new FormData();
  form.append('ajaxcall', '1');
  if (typeof mark === 'string') form.append('mark', mark);
  form.append('file', blob, filename);
  const xhr = new XMLHttpRequest();
  xhr.open('POST', '/imagesave/' + encodePath(path) + '?ajaxcall=1', true);
  xhr.onreadystatechange = function()
  {
    if (xhr.readyState !== 4) return;
    let ok = false, result = '';
    try
    {
      const r = xhr.responseXML.getElementsByTagName('result');
      if (r.length > 0) result = r.item(0).textContent;
      ok = result === 'ok';
    } catch (e) {}
    if (xhr.status === 200 && xhr.responseXML) alertContents(xhr);
    else showNotification('Upload failed (' + xhr.status + ')');
    if (typeof callback === 'function') callback(ok, result);
  };
  xhr.send(form);
}

function scheduleImageSave()
{
  if (!imgDoc || !imgUrl) return;
  if (imgSaveTimer) clearTimeout(imgSaveTimer);
  setSaveStatus('unsaved');
  imgSaveTimer = setTimeout(function() { imgSaveTimer = null; saveImageDoc(); }, 800);
}

// Saves a pending layer change now; the callback runs once nothing is left to save
function flushImageSave(callback)
{
  if (imgSaveTimer)
  {
    clearTimeout(imgSaveTimer);
    imgSaveTimer = null;
    saveImageDoc(callback);
    return;
  }
  if (imgSaving)
  {
    if (typeof callback === 'function') imgSaveWaiters.push(callback);
    return;
  }
  if (typeof callback === 'function') callback();
}

function saveImageDoc(callback)
{
  if (typeof callback === 'function') imgSaveWaiters.push(callback);
  if (imgDoc && imgUrl)
  {
    // One after the other: of two on the way at the same time the older one could arrive last
    imgSaveQueue = imgSaveQueue.filter(function(q) { return q.url !== imgUrl; });
    imgSaveQueue.push({ url: imgUrl, doc: imgDoc });
  }
  if (!imgSaving) nextImageSave();
}

function imageMark(text)
{
  return text.length + ':' + fnv1aHash(text);
}

function nextImageSave()
{
  const next = imgSaveQueue.shift();
  imgSaving = !!next;
  imgSavingUrl = next ? next.url : null;
  if (!next)
  {
    drainImageWaiters();
    return;
  }
  const url = next.url;
  if (imgUrl === url) setSaveStatus('saving');
  ensureServerReadable(next.doc, url, function()
  {
    const text = JSON.stringify(next.doc);
    uploadBytes(url + '.layers.json', new Blob([text], { type: 'application/json' }), 'layers.json', function(ok, result)
    {
      if (ok) imgMarks[url] = imageMark(text);
      if (result === 'changed')
      {
        // Another tab or device has changed the layers: they are shown, or the two would take turns undoing each other
        showNotification('The layers of ' + pathName(url) + ' were changed somewhere else and are shown as they are now. Your last change is not in them.', 12000);
        imgSaveQueue = imgSaveQueue.filter(function(q) { return q.url !== url; });
        if (imgSaveTimer && imgUrl === url)
        {
          clearTimeout(imgSaveTimer);
          imgSaveTimer = null;
        }
        nextImageSave();
        if (currentFileUrl === url) openFile(url);
        return;
      }
      if (imgUrl === url && !imgSaveTimer && !imgSaveQueue.length) setSaveStatus(ok ? 'saved' : 'unsaved');
      nextImageSave();
    }, imgMarks[url]);
  });
}

function drainImageWaiters()
{
  const waiters = imgSaveWaiters;
  imgSaveWaiters = [];
  waiters.forEach(function(f) { f(); });
}

// The server composes layers with ImageIO, which cannot read WebP, AVIF or SVG: those layers are
// converted to PNG copies in "<image>.layers/" before the layer file is written
function ensureServerReadable(doc, url, done)
{
  const pending = doc.layers.filter(function(l) { return IMAGE_SERVER_READABLE.indexOf(pathExt(layerFilePath(l, url))) === -1 && imgCache[layerFilePath(l, url)]; });
  if (pending.length === 0) { done(); return; }
  const layer = pending[0];
  const oldPath = layerFilePath(layer, url);
  const img = imgCache[oldPath];
  const rel = pathName(url) + '.layers/' + pathName(oldPath).replace(/\.[^.]+$/, '') + '-' + fileTimestamp() + '.png';
  imageToPngBlob(img, function(blob)
  {
    uploadBytes(siblingPath(url, rel), blob, 'layer.png', function(ok)
    {
      // On failure the layer keeps its original file: the viewer still shows it, only AI edits cannot use it
      if (!ok) { done(); return; }
      delete layer.url;
      layer.src = rel;
      imgCache[layerFilePath(layer, url)] = img;
      ensureServerReadable(doc, url, done);
    });
  });
}

// =====================================================================================================
// Video viewer, 3D viewer and the video / 3D agents
// =====================================================================================================

function mediaUrlFor(path)
{
  return '/media/' + encodePath(path);
}

function clearFilenameLoading()
{
  const filenameEl = document.getElementById('current-filename');
  if (filenameEl) filenameEl.classList.remove('loading');
  const buffer = document.getElementById('file-content-buffer');
  if (buffer) buffer.value = '';
}

// ----- Video -----
let videoUrl = null;

function openVideoViewer(url)
{
  if (url !== currentFileUrl) return; // the user has gone on to another file
  clearFilenameLoading();
  const player = document.getElementById('video-player');
  const info = document.getElementById('video-info');
  if (!player) return;
  videoUrl = currentFileUrl;
  if (info) info.textContent = 'Loading…';
  player.onloadedmetadata = function()
  {
    if (info) info.textContent = player.videoWidth + '×' + player.videoHeight + ' · ' + formatSeconds(player.duration);
  };
  player.onerror = function()
  {
    if (info) info.textContent = 'The browser cannot play this video';
  };
  player.src = mediaUrlFor(videoUrl);
  player.load();
  showView('video');
}

function pauseVideoViewer()
{
  const player = document.getElementById('video-player');
  if (player && !player.paused) player.pause();
}

function toggleVideoLoop(on)
{
  const player = document.getElementById('video-player');
  if (player) player.loop = !!on;
}

// The frame on screen as a PNG beside the video: to edit it, or to use it as the first frame of the next clip
function saveVideoFrame()
{
  const player = document.getElementById('video-player');
  if (!player || !player.videoWidth || !videoUrl) return;
  const canvas = document.createElement('canvas');
  canvas.width = player.videoWidth;
  canvas.height = player.videoHeight;
  canvas.getContext('2d').drawImage(player, 0, 0);
  canvas.toBlob(function(blob)
  {
    if (!blob) return;
    const name = pathName(videoUrl).replace(/\.[^.]+$/, '') + '-frame-' + Math.round(player.currentTime * 1000) + 'ms.png';
    const target = siblingPath(videoUrl, name);
    uploadBytes(target, blob, name, function(ok)
    {
      if (!ok) return;
      showNotification('Saved ' + name);
      refreshTreeExplorer();
    });
  }, 'image/png');
}

// ----- Audio -----
// The browser's own player, with a waveform above it that shows where the speech and the pauses are and jumps
// on a tap. The waveform is decoded from the whole file here, so long recordings go without one
const AUDIO_WAVE_MAX_BYTES = 40 * 1024 * 1024;
let audioUrl = null;
let audioPeaks = null;      // [min, max] per slice of the recording, null while loading or without a waveform
let audioWaveFrame = null;

function openAudioViewer(url)
{
  if (url !== currentFileUrl) return; // the user has gone on to another file
  clearFilenameLoading();
  const player = document.getElementById('audio-player');
  const info = document.getElementById('audio-info');
  const title = document.getElementById('audio-title');
  const rate = document.getElementById('audio-rate');
  if (!player) return;
  audioUrl = currentFileUrl;
  audioPeaks = null;
  if (title) title.textContent = pathName(audioUrl);
  if (info) info.textContent = 'Loading…';
  player.onloadedmetadata = function()
  {
    if (info) info.textContent = formatSeconds(player.duration);
    drawAudioWave();
  };
  player.onerror = function()
  {
    if (info) info.textContent = 'The browser cannot play this audio';
  };
  player.src = mediaUrlFor(audioUrl);
  player.load();
  // load() resets the speed: the chosen one applies to every recording opened after it
  player.defaultPlaybackRate = player.playbackRate = rate ? parseFloat(rate.value) || 1 : 1;
  showView('audio');
  loadAudioWave(audioUrl);
}

function pauseAudioViewer()
{
  const player = document.getElementById('audio-player');
  if (player && !player.paused) player.pause();
}

function toggleAudioLoop(on)
{
  const player = document.getElementById('audio-player');
  if (player) player.loop = !!on;
}

function setAudioRate(value)
{
  const player = document.getElementById('audio-player');
  if (player) player.defaultPlaybackRate = player.playbackRate = parseFloat(value) || 1;
}

function loadAudioWave(url)
{
  drawAudioWave();
  const Ctx = window.AudioContext || window.webkitAudioContext;
  if (!Ctx || !window.fetch) return;
  fetch(mediaUrlFor(url)).then(function(r)
  {
    const length = parseInt(r.headers.get('Content-Length') || '0', 10);
    if (r.ok && length <= AUDIO_WAVE_MAX_BYTES) return r.arrayBuffer();
    if (r.body && r.body.cancel) r.body.cancel();
    return null;
  }).then(function(buffer)
  {
    if (!buffer || url !== audioUrl) return null;
    const ctx = new Ctx();
    return new Promise(function(resolve, reject)
    {
      // The callback form: older Safari has no promise from decodeAudioData
      const p = ctx.decodeAudioData(buffer, resolve, reject);
      if (p && p.catch) p.catch(function() {});
    }).then(function(decoded)
    {
      if (ctx.close) ctx.close();
      return decoded;
    });
  }).then(function(decoded)
  {
    if (!decoded || url !== audioUrl) return;
    audioPeaks = wavePeaks(decoded, 2000);
    drawAudioWave();
  }).catch(function(e) { console.log('No waveform for this recording:', e); });
}

function wavePeaks(buffer, slices)
{
  const data = buffer.getChannelData(0);
  const step = Math.max(1, Math.floor(data.length / slices));
  const peaks = [];
  for (let start = 0; start < data.length; start += step)
  {
    let min = 0;
    let max = 0;
    const end = Math.min(data.length, start + step);
    for (let i = start; i < end; i++)
    {
      if (data[i] < min) min = data[i];
      else if (data[i] > max) max = data[i];
    }
    peaks.push([min, max]);
  }
  // Relative to the loudest moment, so a quiet recording still shows its shape
  let loudest = 0.05;
  peaks.forEach(function(p) { loudest = Math.max(loudest, -p[0], p[1]); });
  return peaks.map(function(p) { return [p[0] / loudest, p[1] / loudest]; });
}

// The loudest swing of the slices under one pixel column
function wavePeakAt(from, to)
{
  let min = 0;
  let max = 0;
  for (let i = from; i < to && i < audioPeaks.length; i++)
  {
    if (audioPeaks[i][0] < min) min = audioPeaks[i][0];
    if (audioPeaks[i][1] > max) max = audioPeaks[i][1];
  }
  return [min, max];
}

function drawAudioWave()
{
  const canvas = document.getElementById('audio-wave');
  const player = document.getElementById('audio-player');
  if (!canvas || !player) return;
  const w = canvas.clientWidth;
  const h = canvas.clientHeight;
  if (!w || !h) return;
  const dpr = window.devicePixelRatio || 1;
  if (canvas.width !== Math.round(w * dpr) || canvas.height !== Math.round(h * dpr))
  {
    canvas.width = Math.round(w * dpr);
    canvas.height = Math.round(h * dpr);
  }
  const g = canvas.getContext('2d');
  g.setTransform(dpr, 0, 0, dpr, 0, 0);
  g.clearRect(0, 0, w, h);
  const styles = getComputedStyle(canvas);
  const accent = styles.getPropertyValue('--accent').trim() || '#3b82f6';
  const dim = styles.color;
  const played = player.duration ? player.currentTime / player.duration : 0;
  const mid = h / 2;
  if (!audioPeaks)
  {
    g.fillStyle = dim;
    g.fillRect(0, mid - 1, w, 2);
  }
  else
  {
    for (let x = 0; x < w; x++)
    {
      const p = wavePeakAt(Math.floor(x / w * audioPeaks.length), Math.ceil((x + 1) / w * audioPeaks.length));
      g.fillStyle = x / w < played ? accent : dim;
      g.fillRect(x, mid + p[0] * mid * 0.95, 1, Math.max(1, (p[1] - p[0]) * mid * 0.95));
    }
  }
  g.fillStyle = accent;
  g.fillRect(Math.round(played * w) - 1, 0, 2, h);
}

function animateAudioWave()
{
  const player = document.getElementById('audio-player');
  drawAudioWave();
  audioWaveFrame = player && !player.paused && !player.ended ? requestAnimationFrame(animateAudioWave) : null;
}

function cloneVoiceFromPlayer()
{
  if (audioUrl) showVoices(audioUrl);
}

document.addEventListener('DOMContentLoaded', function()
{
  const player = document.getElementById('audio-player');
  const canvas = document.getElementById('audio-wave');
  if (!player || !canvas) return;
  player.addEventListener('play', function() { if (!audioWaveFrame) audioWaveFrame = requestAnimationFrame(animateAudioWave); });
  ['pause', 'seeked', 'ended', 'timeupdate'].forEach(function(type) { player.addEventListener(type, drawAudioWave); });
  canvas.addEventListener('pointerdown', function(e)
  {
    if (!player.duration) return;
    player.currentTime = Math.max(0, Math.min(1, e.offsetX / canvas.clientWidth)) * player.duration;
    drawAudioWave();
  });
  window.addEventListener('resize', function() { if (audioUrl) drawAudioWave(); });
});

// ----- 3D (three.js, loaded only when a model is first opened) -----
let m3 = null;          // viewer state once three.js is loaded
let m3Loading = null;   // the pending import
let modelUrl = null;

function ensureModelViewer()
{
  if (m3) return Promise.resolve(m3);
  if (m3Loading) return m3Loading;
  m3Loading = Promise.all([
    import('three'),
    import('three/addons/loaders/GLTFLoader.js'),
    import('three/addons/loaders/DRACOLoader.js'),
    import('three/addons/controls/OrbitControls.js'),
    import('three/addons/environments/RoomEnvironment.js'),
    import('three/addons/libs/meshopt_decoder.module.js')
  ]).then(function(mods)
  {
    const THREE = mods[0];
    const stage = document.getElementById('model-stage');
    const renderer = new THREE.WebGLRenderer({ antialias: true, alpha: true });
    renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));
    renderer.toneMapping = THREE.NeutralToneMapping;
    stage.appendChild(renderer.domElement);

    const scene = new THREE.Scene();
    const pmrem = new THREE.PMREMGenerator(renderer);
    scene.environment = pmrem.fromScene(new mods[4].RoomEnvironment(), 0.04).texture;

    const camera = new THREE.PerspectiveCamera(40, 1, 0.01, 1000);
    const controls = new mods[3].OrbitControls(camera, renderer.domElement);
    controls.addEventListener('change', renderModel);

    const loader = new mods[1].GLTFLoader();
    const draco = new mods[2].DRACOLoader();
    draco.setDecoderPath('/resources/lib/three/draco/');
    loader.setDRACOLoader(draco);
    loader.setMeshoptDecoder(mods[5].MeshoptDecoder);

    m3 = { THREE: THREE, renderer: renderer, scene: scene, camera: camera, controls: controls, loader: loader, root: null, meshes: [], mode: 'pbr', stats: null };
    if (window.ResizeObserver) new ResizeObserver(resizeModelViewer).observe(stage);
    else window.addEventListener('resize', resizeModelViewer);
    resizeModelViewer();
    return m3;
  });
  return m3Loading;
}

function resizeModelViewer()
{
  if (!m3) return;
  const stage = document.getElementById('model-stage');
  if (!stage || !stage.clientWidth || !stage.clientHeight) return;
  m3.renderer.setSize(stage.clientWidth, stage.clientHeight, false);
  m3.camera.aspect = stage.clientWidth / stage.clientHeight;
  m3.camera.updateProjectionMatrix();
  renderModel();
}

// Rendered on demand (camera moved, mode changed, resized): a still model costs no GPU time
function renderModel()
{
  if (!m3) return;
  const cont = document.getElementById('model-container');
  if (cont && cont.classList.contains('hidden')) return;
  m3.renderer.render(m3.scene, m3.camera);
}

function disposeModel()
{
  if (!m3 || !m3.root) return;
  m3.scene.remove(m3.root);
  const seen = [];
  const disposeMaterial = function(mat)
  {
    if (!mat || seen.indexOf(mat) >= 0) return;
    seen.push(mat);
    ['map', 'normalMap', 'roughnessMap', 'metalnessMap', 'aoMap', 'emissiveMap'].forEach(function(k) { if (mat[k] && mat[k].dispose) mat[k].dispose(); });
    mat.dispose();
  };
  m3.meshes.forEach(function(entry)
  {
    entry.mesh.geometry.dispose();
    (Array.isArray(entry.original) ? entry.original : [entry.original]).forEach(disposeMaterial);
    Object.keys(entry.cache).forEach(function(k) { (Array.isArray(entry.cache[k]) ? entry.cache[k] : [entry.cache[k]]).forEach(function(mat) { if (mat) mat.dispose(); }); });
  });
  m3.root = null;
  m3.meshes = [];
  m3.stats = null;
}

function openModelViewer(url)
{
  if (url !== currentFileUrl) return; // the user has gone on to another file
  clearFilenameLoading();
  showView('model');
  const info = document.getElementById('model-info');
  const openedFor = currentFileUrl;
  modelUrl = openedFor;
  if (info) info.textContent = 'Loading 3D viewer…';
  ensureModelViewer().then(function()
  {
    if (modelUrl !== openedFor) return;
    disposeModel();
    renderModel();
    m3.loader.load(mediaUrlFor(openedFor), function(gltf)
    {
      if (modelUrl !== openedFor) return;
      showModel(gltf.scene);
    }, function(ev)
    {
      if (modelUrl !== openedFor || !info) return;
      info.textContent = ev.total ? 'Loading ' + Math.round(ev.loaded / ev.total * 100) + '% of ' + Math.round(ev.total / 1048576) + ' MB' : 'Loading ' + Math.round(ev.loaded / 1048576) + ' MB…';
    }, function(err)
    {
      if (modelUrl !== openedFor) return;
      console.log('GLB load failed', err);
      if (info) info.textContent = 'This model could not be loaded';
    });
  }).catch(function(err)
  {
    console.log('three.js load failed', err);
    m3Loading = null;
    if (info) info.textContent = 'The 3D viewer could not be loaded (no connection to the CDN?)';
  });
}

function showModel(root)
{
  const THREE = m3.THREE;
  m3.root = root;
  m3.meshes = [];
  const stats = { triangles: 0, vertices: 0, materials: [], hasUv: false, hasVertexColor: false, maps: {} };
  root.traverse(function(obj)
  {
    if (!obj.isMesh) return;
    const geo = obj.geometry;
    m3.meshes.push({ mesh: obj, original: obj.material, cache: {} });
    const pos = geo.attributes.position;
    stats.vertices += pos ? pos.count : 0;
    stats.triangles += geo.index ? geo.index.count / 3 : (pos ? pos.count / 3 : 0);
    if (geo.attributes.uv) stats.hasUv = true;
    if (geo.attributes.color) stats.hasVertexColor = true;
    (Array.isArray(obj.material) ? obj.material : [obj.material]).forEach(function(mat)
    {
      if (stats.materials.indexOf(mat) < 0) stats.materials.push(mat);
      [['map', 'base colour'], ['normalMap', 'normal'], ['roughnessMap', 'roughness'], ['metalnessMap', 'metallic'], ['aoMap', 'occlusion'], ['emissiveMap', 'emissive']].forEach(function(pair)
      {
        const tex = mat[pair[0]];
        if (tex && tex.image && !stats.maps[pair[1]]) stats.maps[pair[1]] = (tex.image.width || '?') + '²';
      });
    });
  });
  m3.stats = stats;
  m3.scene.add(root);

  // Which views make sense for this model
  const select = document.getElementById('model-view-mode');
  const available = { pbr: true, clay: true, normals: true, base: !!stats.maps['base colour'] || stats.hasVertexColor, vertex: stats.hasVertexColor, normalmap: !!stats.maps['normal'], roughness: !!stats.maps['roughness'], metallic: !!stats.maps['metallic'], ao: !!stats.maps['occlusion'], uvchecker: stats.hasUv };
  if (select)
  {
    Array.prototype.forEach.call(select.options, function(opt) { opt.disabled = !available[opt.value]; });
    select.value = 'pbr';
  }
  m3.mode = 'pbr';
  const wire = document.getElementById('model-wireframe');
  if (wire) wire.checked = false;
  const uvToggle = document.getElementById('model-uv-toggle');
  if (uvToggle) uvToggle.disabled = !stats.hasUv;
  if (!stats.hasUv) toggleModelUv(false);

  const info = document.getElementById('model-info');
  if (info)
  {
    const maps = Object.keys(stats.maps).map(function(k) { return k + ' ' + stats.maps[k]; });
    info.textContent = Math.round(stats.triangles).toLocaleString() + ' triangles · ' + stats.vertices.toLocaleString() + ' vertices · '
      + (stats.hasUv ? 'UV' : 'no UV') + (stats.hasVertexColor ? ' · vertex colours' : '') + (maps.length ? ' · ' + maps.join(', ') : ' · no texture maps');
    info.title = info.textContent;
  }
  resetModelCamera();
  const uvPanel = document.getElementById('model-uv');
  if (uvPanel && !uvPanel.classList.contains('hidden')) drawModelUv();
}

function resetModelCamera()
{
  if (!m3 || !m3.root) return;
  const THREE = m3.THREE;
  const box = new THREE.Box3().setFromObject(m3.root);
  const size = box.getSize(new THREE.Vector3());
  const center = box.getCenter(new THREE.Vector3());
  const radius = Math.max(size.x, size.y, size.z) * 0.5 || 1;
  const distance = radius / Math.tan(m3.camera.fov * Math.PI / 360) * 1.5;
  m3.camera.near = distance / 100;
  m3.camera.far = distance * 100;
  m3.camera.position.set(center.x + distance * 0.55, center.y + distance * 0.35, center.z + distance * 0.75);
  m3.camera.updateProjectionMatrix();
  m3.controls.target.copy(center);
  m3.controls.update();
  renderModel();
}

// One texture channel shown as grey (roughness, metallic, occlusion), or a whole map shown as stored (normal map)
function channelMaterial(texture, mask)
{
  const THREE = m3.THREE;
  return new THREE.ShaderMaterial({
    uniforms: { map: { value: texture }, mask: { value: mask ? new THREE.Vector3(mask[0], mask[1], mask[2]) : new THREE.Vector3(0, 0, 0) }, grey: { value: mask ? 1 : 0 } },
    vertexShader: 'varying vec2 vUv; void main() { vUv = uv; gl_Position = projectionMatrix * modelViewMatrix * vec4(position, 1.0); }',
    fragmentShader: 'uniform sampler2D map; uniform vec3 mask; uniform float grey; varying vec2 vUv; void main() { vec3 c = texture2D(map, vUv).rgb; gl_FragColor = vec4(mix(c, vec3(dot(c, mask)), grey), 1.0); }'
  });
}

function uvCheckerTexture()
{
  if (m3.checker) return m3.checker;
  const THREE = m3.THREE;
  const size = 1024, cells = 8, step = size / cells;
  const canvas = document.createElement('canvas');
  canvas.width = canvas.height = size;
  const ctx = canvas.getContext('2d');
  ctx.font = 'bold 44px sans-serif';
  ctx.textAlign = 'center';
  ctx.textBaseline = 'middle';
  for (let y = 0; y < cells; y++) for (let x = 0; x < cells; x++)
  {
    ctx.fillStyle = (x + y) % 2 === 0 ? 'hsl(' + (x * 45) + ', 55%, ' + (38 + y * 4) + '%)' : '#e8e8e8';
    ctx.fillRect(x * step, y * step, step, step);
    ctx.fillStyle = (x + y) % 2 === 0 ? '#ffffff' : '#333333';
    ctx.fillText(String.fromCharCode(65 + x) + (y + 1), x * step + step / 2, y * step + step / 2);
  }
  const tex = new THREE.CanvasTexture(canvas);
  tex.colorSpace = THREE.SRGBColorSpace;
  tex.flipY = false;
  tex.wrapS = tex.wrapT = THREE.RepeatWrapping;
  m3.checker = tex;
  return tex;
}

function modelMaterialFor(original, mode, geometry)
{
  const THREE = m3.THREE;
  const hasColor = !!geometry.attributes.color;
  const hasUv = !!geometry.attributes.uv;
  const clay = function() { return new THREE.MeshStandardMaterial({ color: 0xbdbdbd, roughness: 0.75, metalness: 0 }); };
  switch (mode)
  {
    case 'base': return new THREE.MeshBasicMaterial({ map: original.map || null, color: original.color ? original.color.clone() : 0xffffff, vertexColors: hasColor && !!original.vertexColors });
    case 'vertex': return hasColor ? new THREE.MeshBasicMaterial({ vertexColors: true }) : clay();
    case 'clay': return clay();
    case 'normals': return new THREE.MeshNormalMaterial();
    case 'normalmap': return original.normalMap && hasUv ? channelMaterial(original.normalMap, null) : clay();
    case 'roughness': return original.roughnessMap && hasUv ? channelMaterial(original.roughnessMap, [0, 1, 0]) : clay();
    case 'metallic': return original.metalnessMap && hasUv ? channelMaterial(original.metalnessMap, [0, 0, 1]) : clay();
    case 'ao': return original.aoMap && hasUv ? channelMaterial(original.aoMap, [1, 0, 0]) : clay();
    case 'uvchecker': return hasUv ? new THREE.MeshBasicMaterial({ map: uvCheckerTexture() }) : clay();
    default: return original;
  }
}

function setModelViewMode(mode)
{
  if (!m3 || !m3.root) return;
  m3.mode = mode;
  m3.meshes.forEach(function(entry)
  {
    if (mode === 'pbr') { entry.mesh.material = entry.original; return; }
    if (!entry.cache[mode])
    {
      entry.cache[mode] = Array.isArray(entry.original)
        ? entry.original.map(function(mat) { return modelMaterialFor(mat, mode, entry.mesh.geometry); })
        : modelMaterialFor(entry.original, mode, entry.mesh.geometry);
    }
    entry.mesh.material = entry.cache[mode];
  });
  toggleModelWireframe();
}

function toggleModelWireframe()
{
  if (!m3 || !m3.root) return;
  const box = document.getElementById('model-wireframe');
  const on = !!(box && box.checked);
  m3.meshes.forEach(function(entry)
  {
    const all = [entry.original].concat(Object.keys(entry.cache).map(function(k) { return entry.cache[k]; }));
    all.forEach(function(m) { (Array.isArray(m) ? m : [m]).forEach(function(mat) { if (mat) mat.wireframe = on; }); });
  });
  renderModel();
}

function toggleModelUv(show)
{
  const panel = document.getElementById('model-uv');
  const toggle = document.getElementById('model-uv-toggle');
  if (!panel) return;
  panel.classList.toggle('hidden', !show);
  if (toggle) toggle.checked = !!show;
  requestAnimationFrame(function() { resizeModelViewer(); if (show) drawModelUv(); });
}

// The UV unwrap as a flat picture: the base colour map (when there is one) with every triangle's edges on top
const UV_MAX_TRIANGLES = 200000;

function drawModelUv()
{
  const canvas = document.getElementById('model-uv-canvas');
  const note = document.getElementById('model-uv-note');
  if (!canvas || !m3 || !m3.root) return;
  const size = 1024;
  canvas.width = canvas.height = size;
  const ctx = canvas.getContext('2d');
  ctx.fillStyle = '#1e1e1e';
  ctx.fillRect(0, 0, size, size);

  let background = null;
  m3.meshes.forEach(function(entry)
  {
    (Array.isArray(entry.original) ? entry.original : [entry.original]).forEach(function(mat) { if (!background && mat.map && mat.map.image) background = mat.map.image; });
  });
  if (background) try { ctx.globalAlpha = 0.85; ctx.drawImage(background, 0, 0, size, size); } catch (e) {}
  ctx.globalAlpha = 1;

  let total = 0;
  m3.meshes.forEach(function(entry) { const g = entry.mesh.geometry; if (g.attributes.uv) total += g.index ? g.index.count / 3 : g.attributes.uv.count / 3; });
  const stride = Math.max(1, Math.ceil(total / UV_MAX_TRIANGLES));
  ctx.strokeStyle = background ? 'rgba(255, 255, 255, 0.55)' : 'rgba(120, 200, 255, 0.8)';
  ctx.lineWidth = 0.6;
  ctx.beginPath();
  m3.meshes.forEach(function(entry)
  {
    const g = entry.mesh.geometry;
    const uv = g.attributes.uv;
    if (!uv) return;
    const index = g.index;
    const count = index ? index.count / 3 : uv.count / 3;
    for (let t = 0; t < count; t += stride)
    {
      const a = index ? index.getX(t * 3) : t * 3, b = index ? index.getX(t * 3 + 1) : t * 3 + 1, c = index ? index.getX(t * 3 + 2) : t * 3 + 2;
      // glTF keeps the UV origin at the top left, exactly like a canvas
      ctx.moveTo(uv.getX(a) * size, uv.getY(a) * size);
      ctx.lineTo(uv.getX(b) * size, uv.getY(b) * size);
      ctx.lineTo(uv.getX(c) * size, uv.getY(c) * size);
      ctx.closePath();
    }
  });
  ctx.stroke();
  if (note) note.textContent = stride > 1 ? 'Showing every ' + stride + (stride === 2 ? 'nd' : stride === 3 ? 'rd' : 'th') + ' triangle of ' + Math.round(total).toLocaleString() : Math.round(total).toLocaleString() + ' triangles';
}

// What the 3D view shows right now, as a PNG beside the model
function saveModelSnapshot()
{
  if (!m3 || !m3.root || !modelUrl) return;
  // Rendered and read in the same tick: the drawing buffer is not kept between frames
  m3.renderer.render(m3.scene, m3.camera);
  m3.renderer.domElement.toBlob(function(blob)
  {
    if (!blob) return;
    const name = pathName(modelUrl).replace(/\.[^.]+$/, '') + '-view-' + fileTimestamp() + '.png';
    uploadBytes(siblingPath(modelUrl, name), blob, name, function(ok)
    {
      if (!ok) return;
      showNotification('Saved ' + name);
      refreshTreeExplorer();
    });
  }, 'image/png');
}

// ----- Results of the video / 3D / audio agents -----
// script: the words of a voice-over, shown under its player (translated ones differ from what was typed)
function appendMediaResult(kind, path, timeStr, model, script)
{
  if (!path) return;
  const msgDiv = appendMessage('ai', (kind === 'video' ? '🎬 ' : kind === 'audio' ? '🔊 ' : '🧊 ') + pathName(path), null, timeStr, model);
  if (!msgDiv) return;
  const content = msgDiv.querySelector('.msg-content');
  if (kind === 'video')
  {
    const video = document.createElement('video');
    video.className = 'chat-image-thumb';
    video.controls = true;
    video.preload = 'none';
    video.playsInline = true;
    video.src = mediaUrlFor(path);
    content.appendChild(video);
  }
  else if (kind === 'audio')
  {
    const audio = document.createElement('audio');
    audio.className = 'chat-audio';
    audio.controls = true;
    audio.preload = 'none';
    audio.src = mediaUrlFor(path);
    content.appendChild(audio);
    if (script)
    {
      const words = document.createElement('div');
      words.className = 'audio-script';
      words.textContent = script;
      content.appendChild(words);
    }
  }
  const open = document.createElement('button');
  open.className = 'p-btn';
  open.textContent = kind === '3d' ? 'Open in 3D viewer' : 'Open in player';
  open.onclick = function() { openFileInEditor(path); };
  content.appendChild(open);
  scrollToBottomIfWatching(document.getElementById('chat-history'));
}

function onMediaDone(data)
{
  appendMediaResult(data.kind, data.path, null, data.model, data.text);
  refreshTreeExplorer();
  openFileOfAi(data.path);
}

// ----- Settings of the video / 3D model, generated from the parameter list the model publishes -----
function mediaModelInfoFor(kind)
{
  const select = document.getElementById(kind + '-model-select');
  return select && select.value && window.mediaModelInfo ? window.mediaModelInfo[select.value] || null : null;
}

function mediaStorageKey(kind)
{
  const select = document.getElementById(kind + '-model-select');
  return 'aether.media.' + kind + '.' + (select ? select.value : '');
}

function updateMediaControls()
{
  ['video', 'model3d'].forEach(function(kind)
  {
    const on = !!(currentAgent && currentAgent[kind]);
    const select = document.getElementById(kind + '-model-select');
    const box = document.getElementById(kind + '-ai-controls');
    if (select) select.classList.toggle('hidden', !on);
    if (box) box.classList.toggle('hidden', !on);
    if (on) renderMediaParams(kind);
  });
}

function renderMediaParams(kind)
{
  const box = document.getElementById(kind + '-ai-controls');
  if (!box) return;
  box.textContent = '';
  const info = mediaModelInfoFor(kind);
  let saved = {};
  try { saved = JSON.parse(localStorage.getItem(mediaStorageKey(kind)) || '{}'); } catch (e) {}

  const addField = function(name, spec)
  {
    const label = document.createElement('label');
    label.title = spec.description || name;
    label.appendChild(document.createTextNode(name.replace(/_/g, ' ') + ' '));
    let input;
    if (spec.type === 'enum' || spec.type === 'bool')
    {
      input = document.createElement('select');
      const auto = document.createElement('option');
      auto.value = '';
      auto.textContent = spec.default !== undefined ? 'default (' + spec.default + ')' : 'default';
      input.appendChild(auto);
      (spec.type === 'bool' ? ['true', 'false'] : (spec.values || [])).forEach(function(v)
      {
        const opt = document.createElement('option');
        opt.value = String(v);
        opt.textContent = spec.type === 'bool' ? (v === 'true' ? 'on' : 'off') : String(v);
        input.appendChild(opt);
      });
    }
    else
    {
      input = document.createElement('input');
      input.type = spec.type === 'int' || spec.type === 'number' ? 'number' : 'text';
      if (spec.min !== undefined) input.min = spec.min;
      if (spec.max !== undefined) input.max = spec.max;
      if (spec.type === 'number') input.step = 'any';
      else if (spec.step !== undefined) input.step = spec.step;
      input.placeholder = spec.default !== undefined ? String(spec.default) : 'auto';
      if (input.type === 'text') input.className = 'media-text-field';
    }
    input.dataset.param = name;
    if (saved[name] !== undefined) input.value = saved[name];
    input.onchange = function() { saveMediaParams(kind); };
    label.appendChild(input);
    box.appendChild(label);
  };

  const params = info && info.parameters ? info.parameters : null;
  if (kind === 'video')
  {
    // The longest clip the model accepts, from its own frame limit; its default length applies when the field is empty
    const frames = params && params.frames ? params.frames : null;
    const fps = params && params.fps && typeof params.fps.default === 'number' ? params.fps.default : 24;
    const maxSeconds = frames && frames.max ? Math.floor(frames.max / fps) : 20;
    const defaultSeconds = frames && typeof frames.default === 'number' ? Math.round(frames.default / fps) : undefined;
    addField('seconds', { type: 'number', min: 1, max: maxSeconds, default: defaultSeconds, description: 'Clip length in seconds, up to ' + maxSeconds + ' for this model. Empty uses the model\'s own default. Longer clips take proportionally longer to generate.' });
  }
  if (params)
  {
    Object.keys(params).forEach(function(name)
    {
      const spec = params[name];
      // Pictures come from the order strip, the prompt from the chat box, and the length is asked as seconds
      if (!spec || spec.type === 'image' || name === 'prompt' || name === 'frames') return;
      addField(name, spec);
    });
  }
  else if (kind === 'video')
  {
    addField('size', { type: 'string', description: 'WIDTHxHEIGHT, e.g. 768x448' });
    addField('steps', { type: 'int', min: 1, max: 100 });
    addField('seed', { type: 'int', min: 0 });
  }

  const addFrameBox = function(id, text, title, on)
  {
    const label = document.createElement('label');
    label.title = title;
    const check = document.createElement('input');
    check.type = 'checkbox';
    check.id = id;
    check.checked = on;
    check.onchange = function() { saveMediaParams(kind); };
    label.appendChild(check);
    label.appendChild(document.createTextNode(' ' + text));
    box.appendChild(label);
  };
  if (kind === 'video' && (!params || params.image))
  {
    const label = document.createElement('label');
    label.title = 'The size of a clip that starts from a picture. Matching the aspect ratio keeps the picture from being stretched or cropped; the width and height fields then only set how many pixels the clip has.';
    const select = document.createElement('select');
    [['aspect', 'Size: Image 1 aspect ratio'], ['image', 'Size: Image 1 resolution'], ['set', 'Size: as set']].forEach(function(pair)
    {
      const opt = document.createElement('option');
      opt.value = pair[0];
      opt.textContent = pair[1];
      select.appendChild(opt);
    });
    select.dataset.param = 'size_from';
    select.value = saved.size_from || 'aspect';
    select.onchange = function() { saveMediaParams(kind); };
    label.appendChild(select);
    box.appendChild(label);
  }
  if (kind === 'video' && (!params || params.image)) addFrameBox('video-first-frame', 'First frame: Image 1', 'Animate Image 1 of the strip above the prompt (image-to-video). Untick for text-to-video.', saved.__first !== false);
  if (kind === 'video' && params && params.end_image) addFrameBox('video-last-frame', 'Last frame: Image 2', 'End the clip on Image 2 of the strip above the prompt.', saved.__last === true);
  if (kind === 'model3d')
  {
    const note = document.createElement('span');
    note.textContent = 'Builds from Image 1';
    note.title = 'The 3D model is built from Image 1 of the strip above the prompt: one object, whole, on a plain or transparent background.';
    box.appendChild(note);
  }
  if (info && (info.title || info.description))
  {
    box.title = (info.title ? info.title + '. ' : '') + (info.description || '');
  }
}

function saveMediaParams(kind)
{
  const box = document.getElementById(kind + '-ai-controls');
  if (!box) return;
  const values = {};
  box.querySelectorAll('[data-param]').forEach(function(el) { if (el.value !== '') values[el.dataset.param] = el.value; });
  const first = document.getElementById('video-first-frame');
  const last = document.getElementById('video-last-frame');
  if (kind === 'video' && first) values.__first = first.checked;
  if (kind === 'video' && last) values.__last = last.checked;
  try { localStorage.setItem(mediaStorageKey(kind), JSON.stringify(values)); } catch (e) {}
}

// The form as request fields; an empty field is left out so the model's own default applies
function mediaParamsFromPane(kind)
{
  const box = document.getElementById(kind + '-ai-controls');
  const values = {};
  if (!box) return values;
  box.querySelectorAll('[data-param]').forEach(function(el) { if (el.value !== '') values[el.dataset.param] = el.value; });
  if (kind === 'video')
  {
    const inputs = getInputImageFiles();
    const first = document.getElementById('video-first-frame');
    const last = document.getElementById('video-last-frame');
    if (first && first.checked && inputs.length > 0) values.image = 'Image 1';
    if (last && last.checked && inputs.length > 1) values.end_image = 'Image 2';
  }
  return values;
}

// ----- The Audio Studio: speech model, voice, language, format -----
// The settings are kept per browser. The voices live on the speech model's server: the list is asked for when
// the Audio Studio is chosen or its model changes, and comes back as the options of the voice select
const AUDIO_SETTINGS_KEY = 'aether.audio';
let audioVoicesLoaded = false;

function updateAudioControls()
{
  const on = !!(currentAgent && currentAgent.audio);
  const select = document.getElementById('audio-model-select');
  const box = document.getElementById('audio-ai-controls');
  if (select) select.classList.toggle('hidden', !on);
  if (box) box.classList.toggle('hidden', !on);
  if (on) loadVoiceOptions();
}

function loadVoiceOptions()
{
  const select = document.getElementById('audio-model-select');
  makeRequest('voices', 'action=options&model=' + encodeURIComponent(select ? select.value : ''), false);
}

function savedAudioSettings()
{
  try { return JSON.parse(localStorage.getItem(AUDIO_SETTINGS_KEY) || '{}'); } catch (e) { return {}; }
}

// Called by voices.jsp once the voice select is re-rendered: the saved voice is chosen again, or the voice just cloned
function applyAudioVoice(chosen)
{
  const voice = document.getElementById('audio-voice-select');
  audioVoicesLoaded = true;
  if (voice) voice.value = chosen || savedAudioSettings().voice || '';
  // A saved voice that was deleted meanwhile
  if (voice && voice.selectedIndex < 0) voice.value = '';
  if (chosen) saveAudioSettings();
  updateAiOptionsSummary();
}

// The pane as request fields; an empty field is left out so the default applies
function audioParamsFromPane()
{
  const box = document.getElementById('audio-ai-controls');
  const values = {};
  if (box) box.querySelectorAll('[data-param]').forEach(function(el) { if (el.value !== '') values[el.dataset.param] = el.value; });
  return values;
}

function saveAudioSettings()
{
  const values = audioParamsFromPane();
  // Until the voice list has arrived the select knows only the default voice: the saved one must survive that
  if (!audioVoicesLoaded && savedAudioSettings().voice) values.voice = savedAudioSettings().voice;
  try { localStorage.setItem(AUDIO_SETTINGS_KEY, JSON.stringify(values)); } catch (e) {}
}

document.addEventListener('DOMContentLoaded', function()
{
  const box = document.getElementById('audio-ai-controls');
  if (!box) return;
  const saved = savedAudioSettings();
  // The voice is restored by applyAudioVoice: its options are not there yet
  box.querySelectorAll('[data-param]').forEach(function(el) { if (el.dataset.param !== 'voice' && saved[el.dataset.param] !== undefined) el.value = saved[el.dataset.param]; });
  box.addEventListener('change', saveAudioSettings);
});

// The voice library dialog. The recording offered for a clone: the one given, else the open audio or video
// file, else the first ticked one
function showVoices(sample)
{
  const select = document.getElementById('audio-model-select');
  let path = sample;
  if (!path)
  {
    const files = getSelectedContextFiles().filter(function(f) { return isAudioFile(f) || isVideoFile(f); });
    if (currentFileUrl && (isAudioFile(currentFileUrl) || isVideoFile(currentFileUrl))) files.unshift(currentFileUrl);
    path = files.length ? files[0] : '';
  }
  showDialog('voices', 'model=' + encodeURIComponent(select ? select.value : '') + (path ? '&sample=' + encodeURIComponent(path) : ''));
}

function deleteVoice(name)
{
  const panel = document.getElementById('voices-panel');
  showConfirm('Delete the voice "' + name + '" from the library? Voice-overs already made keep their sound.', function()
  {
    makeRequest('voices', 'action=delete&name=' + encodeURIComponent(name) + '&model=' + encodeURIComponent(panel ? panel.dataset.model : ''), false);
  }, 'Delete');
}

// Sent as multipart, so a recording from this device goes along (it is passed on, never stored in the project);
// the answer re-renders the dialog with the result
function submitVoiceClone(form)
{
  const data = new FormData(form);
  data.append('ajaxcall', '1');
  data.append('action', 'clone');
  const file = form.querySelector('input[type=file]');
  if (file && (!file.files || !file.files.length)) data.delete('file');
  const btn = document.getElementById('voice-clone-btn');
  if (btn)
  {
    btn.disabled = true;
    btn.textContent = 'Cloning…';
  }
  const xhr = new XMLHttpRequest();
  xhr.open('POST', '/voices?ajaxcall=1', true);
  xhr.onreadystatechange = function()
  {
    if (xhr.readyState !== 4) return;
    if (xhr.status === 200 && xhr.responseXML)
    {
      alertContents(xhr);
      return;
    }
    // Inside the dialog: a toast cannot be read behind the dialog's backdrop
    const panel = document.querySelector('#voices-panel .setup-content');
    let banner = panel ? panel.querySelector('.provider-msg') : null;
    if (panel && !banner)
    {
      banner = document.createElement('div');
      panel.insertBefore(banner, panel.children[1] || null);
    }
    if (banner)
    {
      banner.className = 'provider-msg error';
      banner.textContent = 'Cloning failed (' + (xhr.status || 'no connection') + '). Nothing was added.';
      banner.scrollIntoView({ block: 'nearest' });
    }
    else showNotification('Cloning failed (' + xhr.status + ')');
    if (btn)
    {
      btn.disabled = false;
      btn.textContent = 'Clone voice';
    }
  };
  xhr.send(data);
  return false;
}

// =====================================================================================================
// Markdown viewer and the media of a document
// =====================================================================================================
// Standard syntax only. marked (CommonMark plus GitHub's tables and task lists) turns the text into HTML, and the HTML
// people write in Markdown, which CommonMark passes through, is honoured: <img width="300">, <video>, <audio>. An image
// link to a video or a sound, ![a](clip.mp4), plays as well, as it does on GitLab and in pandoc. Relative paths start at
// the document's folder and are served by the same /image/ and /media/ commands as the viewers, on every provider.
const MD_VIEW_KEY = 'aether.markdownView';
const MD_FOLDER_KEY = 'aether.docMediaFolder';
const MD_UPLOAD_MAX_BYTES = 100 * 1024 * 1024;
// A document can come from anywhere and this page holds the user's session: whatever is not listed here never reaches
// the page. The rest is unwrapped, so its text stays; these go with their content
const MD_DROPPED_TAGS = new Set(['script', 'style', 'iframe', 'frame', 'frameset', 'object', 'embed', 'applet', 'svg', 'math', 'template', 'link', 'meta', 'base', 'title', 'noscript', 'noembed', 'noframes', 'textarea', 'select', 'button']);
const MD_ALLOWED_TAGS = new Set(['h1', 'h2', 'h3', 'h4', 'h5', 'h6', 'p', 'br', 'hr', 'blockquote', 'pre', 'code', 'em', 'strong', 'b', 'i', 'u', 's', 'del', 'ins', 'mark', 'small', 'sub', 'sup', 'kbd', 'samp', 'var', 'abbr', 'cite', 'q', 'dfn', 'span', 'div', 'center', 'ul', 'ol', 'li', 'dl', 'dt', 'dd', 'table', 'thead', 'tbody', 'tfoot', 'tr', 'th', 'td', 'caption', 'colgroup', 'col', 'a', 'img', 'video', 'audio', 'source', 'figure', 'figcaption', 'details', 'summary', 'input', 'ruby', 'rt', 'rp']);
const MD_GLOBAL_ATTRS = new Set(['title', 'lang', 'dir', 'align']);
const MD_TAG_ATTRS = { a: ['href'], img: ['src', 'alt', 'width', 'height'], video: ['src', 'poster', 'loop', 'muted', 'width', 'height'], audio: ['src', 'loop', 'muted'], source: ['src', 'type'], td: ['colspan', 'rowspan'], th: ['colspan', 'rowspan', 'scope'], ol: ['start', 'reversed', 'type'], li: ['value'], details: ['open'], col: ['span'], colgroup: ['span'], input: ['type', 'checked', 'disabled'] };

let markdownRendered = null;     // the document and text on screen, so nothing is rendered twice
let markdownRenderTimer = null;
let editorDocUrl = null;         // the document the editor holds, null until its text has arrived

function markdownViewPreferred()
{
  try { return localStorage.getItem(MD_VIEW_KEY) === 'view'; } catch (e) { return false; }
}

function toggleMarkdownView()
{
  if (pendingEditReview)
  {
    showNotification('Finish the review of the AI\'s change first');
    return;
  }
  const box = document.getElementById('markdown-container');
  const toViewer = !!box && box.classList.contains('hidden');
  try { localStorage.setItem(MD_VIEW_KEY, toViewer ? 'view' : 'edit'); } catch (e) {}
  showView(toViewer ? 'markdown' : 'editor');
}

// The header offers View or Edit for a document, and adding media only while its text is on screen
function updateMarkdownTools(view)
{
  const isDoc = (view === 'editor' || view === 'markdown') && isMarkdownFile(currentFileUrl);
  const toggle = document.getElementById('md-toggle-btn');
  const add = document.getElementById('md-add-btn');
  const label = document.getElementById('edit-label');
  if (toggle)
  {
    toggle.classList.toggle('hidden', !isDoc);
    toggle.textContent = view === 'markdown' ? 'Edit' : 'View';
  }
  if (add) add.classList.toggle('hidden', !isDoc || view !== 'editor');
  if (label) label.classList.toggle('hidden', isDoc || view !== 'editor');
  const find = document.getElementById('find-btn');
  if (find) find.classList.toggle('hidden', view !== 'editor');
  if (view !== 'editor') closeFindBar();
}

function showMarkdownView()
{
  initEditor();
  // The phone's keyboard must not stay up for a text field that is now hidden
  const active = document.activeElement;
  const editorCont = document.getElementById('editor-container');
  if (active && editorCont && editorCont.contains(active)) active.blur();
  renderMarkdownView();
}

function pauseMarkdownMedia()
{
  document.querySelectorAll('#markdown-view video, #markdown-view audio').forEach(function(m) { if (!m.paused) m.pause(); });
}

// The viewer follows the text: typing, the AI's edits and a reloaded file all pass through the editor
function scheduleMarkdownRender()
{
  const box = document.getElementById('markdown-container');
  if (!box || box.classList.contains('hidden')) return;
  if (markdownRenderTimer) clearTimeout(markdownRenderTimer);
  markdownRenderTimer = setTimeout(function()
  {
    markdownRenderTimer = null;
    renderMarkdownView();
  }, 400);
}

function renderMarkdownView()
{
  const box = document.getElementById('markdown-container');
  const view = document.getElementById('markdown-view');
  if (!box || !view || !editor || box.classList.contains('hidden')) return;
  if (currentFileUrl !== editorDocUrl)
  {
    view.textContent = '';
    markdownRendered = null;
    return;
  }
  const text = editor.getValue();
  const signature = currentFileUrl + '\n' + text;
  if (signature === markdownRendered) return;
  const sameDoc = markdownRendered !== null && markdownRendered.indexOf(currentFileUrl + '\n') === 0;
  markdownRendered = signature;
  // What is on screen stays when the text around it changes. These files are served without a browser cache, so each
  // picture would load again and make the page jump, and a playing clip would stop
  const onScreen = new Map();
  view.querySelectorAll('img, video, audio').forEach(function(el)
  {
    const key = markdownMediaKey(el);
    if (!onScreen.has(key)) onScreen.set(key, []);
    onScreen.get(key).push(el);
  });
  view.textContent = '';

  let html = null;
  if (window.marked) try { html = window.marked.parse(text, { gfm: true, breaks: false }); } catch (e) { console.log('Markdown not rendered:', e); }
  if (html === null)
  {
    const note = document.createElement('div');
    note.className = 'md-missing';
    note.textContent = '⚠ The Markdown library could not be loaded, so this is the plain text.';
    const pre = document.createElement('pre');
    pre.textContent = text;
    view.appendChild(note);
    view.appendChild(pre);
    return;
  }
  // Parsed in a document of its own, where nothing runs or loads, and moved over node by node: never parsed again
  const body = new DOMParser().parseFromString(html, 'text/html').body;
  sanitizeMarkdownNode(body);
  prepareMarkdownDocument(body);
  // A placeholder for now: an element that enters this other document even briefly starts loading all over again
  const kept = [];
  body.querySelectorAll('img, video, audio').forEach(function(el)
  {
    const same = onScreen.get(markdownMediaKey(el));
    if (!same || !same.length) return;
    const slot = body.ownerDocument.createElement('span');
    el.parentNode.replaceChild(slot, el);
    kept.push([slot, same.shift()]);
  });
  while (body.firstChild) view.appendChild(body.firstChild);
  kept.forEach(function(pair) { pair[0].parentNode.replaceChild(pair[1], pair[0]); });
  if (!sameDoc) box.scrollTop = 0;
}

function markdownMediaKey(el)
{
  return el.localName + ' ' + Array.from(el.attributes).map(function(a) { return a.name + '=' + a.value; }).join(' ');
}

function sanitizeMarkdownNode(parent)
{
  Array.from(parent.childNodes).forEach(function(node)
  {
    if (node.nodeType === 3) return;
    const tag = node.nodeType === 1 && node.namespaceURI === 'http://www.w3.org/1999/xhtml' ? node.localName : null;
    const checkbox = tag === 'input' && (node.getAttribute('type') || '').toLowerCase() === 'checkbox';
    if (tag === null || MD_DROPPED_TAGS.has(tag) || (tag === 'input' && !checkbox))
    {
      parent.removeChild(node);
      return;
    }
    sanitizeMarkdownNode(node);
    if (!MD_ALLOWED_TAGS.has(tag))
    {
      while (node.firstChild) parent.insertBefore(node.firstChild, node);
      parent.removeChild(node);
      return;
    }
    const own = MD_TAG_ATTRS[tag] || [];
    Array.from(node.attributes).forEach(function(attr)
    {
      if (!MD_GLOBAL_ATTRS.has(attr.name) && own.indexOf(attr.name) < 0) node.removeAttribute(attr.name);
    });
    if (checkbox) node.setAttribute('disabled', '');
  });
}

// The scheme of a URL as a browser reads it, which ignores control characters and spaces inside it
function markdownUrlScheme(url)
{
  const m = /^([a-z][a-z0-9+.-]*):/i.exec(url.replace(/[\u0000-\u0020\u007f-\u009f]/g, ''));
  return m ? m[1].toLowerCase() : null;
}

// A document's link as a project path, or null when it leaves the project or only points inside the document. It starts
// at the document's folder and goes down into sub folders by name, which every provider resolves, Google Drive below
// a folder's id too. ".." goes up where the path has a named parent; a leading slash means the project's root
function markdownProjectPath(url)
{
  const target = url.trim().replace(/\\/g, '/');
  if (!target || target.charAt(0) === '#' || target.indexOf('//') === 0 || markdownUrlScheme(target)) return null;
  let decoded = target.split(/[?#]/)[0];
  try { decoded = decodeURIComponent(decoded); } catch (e) {}
  const fromRoot = target.charAt(0) === '/' && window.workingDir && currentFileUrl.indexOf(window.workingDir + '/') === 0;
  const parts = (fromRoot ? window.workingDir : pathDir(currentFileUrl)).split('/');
  decoded.split('/').forEach(function(name)
  {
    if (name === '..')
    {
      if (parts.length > 1) parts.pop();
    }
    else if (name !== '' && name !== '.') parts.push(name);
  });
  return parts.join('/');
}

// A full address may only lead away from Aether. On Aether's own host the browser sends the login along, so a
// document could run a command (delete, log out) by naming its address as a picture
function markdownIsForeignUrl(url)
{
  try
  {
    return new URL(url.trim(), window.location.href).hostname !== window.location.hostname;
  }
  catch (e)
  {
    return false;
  }
}

function markdownMediaUrl(src, tag)
{
  const path = markdownProjectPath(src);
  if (path) return tag === 'img' ? imageUrlFor(path) : mediaUrlFor(path);
  const scheme = markdownUrlScheme(src);
  if (scheme === 'http' || scheme === 'https' || (!scheme && src.trim().replace(/\\/g, '/').indexOf('//') === 0)) return markdownIsForeignUrl(src) ? src : null;
  return tag === 'img' && /^data:image\//i.test(src.trim()) ? src : null;
}

function markdownMediaFailed(el)
{
  const media = el.localName === 'source' ? el.parentNode : el;
  if (!media || !media.parentNode) return;
  const note = el.ownerDocument.createElement('div');
  note.className = 'md-missing';
  note.textContent = '⚠ Could not load ' + (el.getAttribute('data-md-src') || '');
  media.parentNode.replaceChild(note, media);
}

function markdownIsOnlyMedia(node)
{
  if (node.nodeType === 3) return !node.textContent.trim();
  if (node.nodeType !== 1) return true;
  if (['img', 'video', 'audio', 'br', 'figcaption'].indexOf(node.localName) >= 0) return true;
  return node.localName === 'a' && Array.from(node.childNodes).every(markdownIsOnlyMedia);
}

// A picture on a line of its own fills the column. One inside a sentence (a badge, say) keeps its size, and so does
// anything with a size written in the document: that is how Markdown sets one
function markdownTakesFullWidth(el)
{
  if (el.localName === 'audio') return true;
  if (el.hasAttribute('width') || el.hasAttribute('height')) return false;
  if (el.localName === 'video') return true;
  const box = el.parentNode.localName === 'a' ? el.parentNode.parentNode : el.parentNode;
  if (['p', 'div', 'center', 'figure', 'body'].indexOf(box.localName) < 0) return false;
  return Array.from(box.childNodes).every(markdownIsOnlyMedia);
}

function markdownSlug(text)
{
  return text.trim().toLowerCase().replace(/[^\p{L}\p{N}\s_-]/gu, '').replace(/\s/g, '-');
}

// Documents whose pictures from other sites the user has asked for, until the page is loaded again
let foreignMediaShown = {};

// Loading a picture tells its server who reads this, and its address can carry more: a text an AI was talked into could
// send out what it has read. So it waits for a click
function markdownForeignNote(el, url)
{
  const doc = el.ownerDocument;
  const media = el.localName === 'source' ? el.parentNode : el;
  if (!media.parentNode) return;
  const button = doc.createElement('button');
  button.setAttribute('type', 'button');
  button.className = 'md-foreign';
  button.setAttribute('title', url);
  let host = url;
  try { host = new URL(url, window.location.href).hostname; } catch (e) {}
  button.textContent = '🖼 ' + (media.getAttribute('alt') || media.getAttribute('title') || 'Picture') + ' (from ' + host + '). Show what this document has from other sites';
  // Inside a link the click would follow that
  const link = media.closest('a');
  (link || media).parentNode.insertBefore(button, link || media);
  media.parentNode.removeChild(media);
}

function prepareMarkdownDocument(root)
{
  Array.from(root.querySelectorAll('img')).forEach(function(img)
  {
    const src = img.getAttribute('src') || '';
    const clean = src.split(/[?#]/)[0];
    const tag = isVideoFile(clean) ? 'video' : isAudioFile(clean) ? 'audio' : null;
    if (!tag) return;
    const player = root.ownerDocument.createElement(tag);
    player.setAttribute('src', src);
    const label = img.getAttribute('title') || img.getAttribute('alt');
    if (label) player.setAttribute('title', label);
    img.parentNode.replaceChild(player, img);
  });

  Array.from(root.querySelectorAll('img, video, audio, source')).forEach(function(el)
  {
    const tag = el.localName;
    if (tag === 'source' && ['video', 'audio'].indexOf(el.parentNode.localName) < 0)
    {
      el.parentNode.removeChild(el);
      return;
    }
    if (tag === 'video' || tag === 'audio')
    {
      el.setAttribute('controls', '');
      el.setAttribute('preload', 'metadata');
    }
    if (tag === 'video') el.setAttribute('playsinline', '');
    const src = el.getAttribute('src');
    if (src === null) return;
    const url = markdownMediaUrl(src, tag);
    el.setAttribute('data-md-src', src);
    if (url && markdownIsForeignUrl(url) && !/^data:/i.test(url.trim()) && !foreignMediaShown[currentFileUrl]) markdownForeignNote(el, url);
    else if (url) el.setAttribute('src', url);
    else markdownMediaFailed(el);
  });

  Array.from(root.querySelectorAll('video[poster]')).forEach(function(video)
  {
    const url = markdownMediaUrl(video.getAttribute('poster'), 'img');
    if (url && (foreignMediaShown[currentFileUrl] || !markdownIsForeignUrl(url) || /^data:/i.test(url.trim()))) video.setAttribute('poster', url);
    else video.removeAttribute('poster');
  });

  Array.from(root.querySelectorAll('img, video, audio')).forEach(function(el)
  {
    if (markdownTakesFullWidth(el)) el.classList.add('md-media');
    if (el.localName === 'img') el.setAttribute('loading', 'lazy');
  });

  Array.from(root.querySelectorAll('a[href]')).forEach(function(a)
  {
    const href = a.getAttribute('href');
    const path = markdownProjectPath(href);
    if (path)
    {
      // Opens inside the app on a click; the real address is for "open in a new tab"
      a.setAttribute('data-md-file', path);
      a.setAttribute('href', '/read/' + encodePath(path));
      return;
    }
    if (href.trim().charAt(0) === '#') return;
    const scheme = markdownUrlScheme(href);
    if (scheme === null ? href.trim().indexOf('//') !== 0 : ['http', 'https', 'mailto', 'tel'].indexOf(scheme) < 0)
    {
      a.removeAttribute('href');
      return;
    }
    a.setAttribute('target', '_blank');
    a.setAttribute('rel', 'noopener noreferrer');
  });

  // Links like [Chapter 2](#chapter-2). An attribute, not an id: a document must not be able to shadow an id of the app
  const used = new Map();
  Array.from(root.querySelectorAll('h1, h2, h3, h4, h5, h6')).forEach(function(h)
  {
    const slug = markdownSlug(h.textContent);
    const n = used.get(slug) || 0;
    used.set(slug, n + 1);
    h.setAttribute('data-anchor', n ? slug + '-' + n : slug);
  });
}

function scrollMarkdownTo(fragment)
{
  let slug = fragment;
  try { slug = decodeURIComponent(fragment); } catch (e) {}
  slug = slug.toLowerCase();
  const target = Array.from(document.querySelectorAll('#markdown-view [data-anchor]')).find(function(h) { return h.getAttribute('data-anchor') === slug; });
  if (!target) return;
  // The viewer's own scroll only: scrollIntoView would also move #workspace, which then hides the header for good
  const box = document.getElementById('markdown-container');
  const align = function() { box.scrollTop += target.getBoundingClientRect().top - box.getBoundingClientRect().top; };
  align();
  // The pictures above it load only now that they come into view, and push it down: once more when they have
  setTimeout(align, 700);
}

function openMarkdownLink(path)
{
  if (!isSupportedFile(path)) showNotification('File type unsupported: ' + pathName(path));
  else openFile(path);
}

document.addEventListener('DOMContentLoaded', function()
{
  const view = document.getElementById('markdown-view');
  if (!view) return;
  // Load errors do not bubble: caught on the way down. Only the last <source> of a player means nothing could play
  view.addEventListener('error', function(e)
  {
    const el = e.target;
    if (!el || !el.getAttribute || !el.hasAttribute('data-md-src')) return;
    if (el.localName === 'source' && el.nextElementSibling) return;
    markdownMediaFailed(el);
  }, true);
  view.addEventListener('click', function(e)
  {
    if (e.target.classList && e.target.classList.contains('md-foreign'))
    {
      foreignMediaShown[currentFileUrl] = true;
      const top = document.getElementById('markdown-container').scrollTop;
      markdownRendered = null;
      renderMarkdownView();
      document.getElementById('markdown-container').scrollTop = top;
      return;
    }
    const link = e.target.closest ? e.target.closest('a[href]') : null;
    if (!link) return;
    const file = link.getAttribute('data-md-file');
    if (file)
    {
      e.preventDefault();
      openMarkdownLink(file);
    }
    else if (link.getAttribute('href').trim().charAt(0) === '#')
    {
      e.preventDefault();
      scrollMarkdownTo(link.getAttribute('href').trim().substring(1));
    }
  });
});

// ----- Adding media to a document -----
function showDocMedia()
{
  if (!currentFileUrl || !isMarkdownFile(currentFileUrl)) return;
  if (pendingEditReview)
  {
    showNotification('Finish the review of the AI\'s change first');
    return;
  }
  showDialog('docmedia/' + encodePath(currentFileUrl), '');
}

// Called by docmedia.jsp when the dialog has been rendered
function initDocMediaDialog()
{
  const folder = document.getElementById('doc-media-folder');
  try { if (folder) folder.value = localStorage.getItem(MD_FOLDER_KEY) || ''; } catch (e) {}
}

function showDocMediaProblem(text)
{
  const msg = document.getElementById('doc-media-msg');
  if (!msg) return;
  msg.textContent = text;
  msg.classList.remove('hidden');
  // It sits at the top of the dialog, which may have been scrolled down to the picture grid
  for (let el = msg.parentElement; el && el.tagName !== 'BODY'; el = el.parentElement) el.scrollTop = 0;
}

// Only what a link cannot hold as it is gets encoded: names in any alphabet stay readable in the text
function markdownPathSegment(segment)
{
  return segment.replace(/[\s%&()<>\[\]#?"\\]/g, function(c)
  {
    if (c === '(') return '%28';
    if (c === ')') return '%29';
    return encodeURIComponent(c);
  });
}

// What goes into the text is standard and reads the same in any other tool: a Markdown image, or an HTML5 player,
// which CommonMark allows as it is
function docMediaMarkup(rel, kind, description)
{
  const path = rel.split('/').map(markdownPathSegment).join('/');
  if (kind === 'image')
  {
    const stem = pathName(rel).replace(/\.[^.]*$/, '').replace(/[-_]+/g, ' ');
    return '![' + (description || stem).replace(/([\\\[\]])/g, '\\$1') + '](' + path + ')';
  }
  const title = description ? ' title="' + description.replace(/&/g, '&amp;').replace(/"/g, '&quot;').replace(/</g, '&lt;') + '"' : '';
  return '<' + kind + ' src="' + path + '" controls' + title + '></' + kind + '>';
}

// At the cursor, as a paragraph of its own: inside a sentence a picture would keep its small inline form.
// One blank line on each side, whatever was there already, and the cursor ends up on the blank line below it
function insertMarkdownBlock(text)
{
  if (!editor) return;
  const cursor = editor.getCursor();
  const line = editor.getLine(cursor.line) || '';
  const before = line.substring(0, cursor.ch);
  const after = line.substring(cursor.ch);
  const hasNext = cursor.line < editor.lineCount() - 1;
  const nextBlank = hasNext && !editor.getLine(cursor.line + 1).trim();
  let prefix = '';
  if (before.trim()) prefix = '\n\n';
  else if (cursor.line > 0 && editor.getLine(cursor.line - 1).trim()) prefix = '\n';
  let suffix = '\n\n';
  if (!after.trim() && hasNext) suffix = nextBlank ? '' : '\n';
  editor.replaceRange(prefix + text + suffix, cursor);
  if (!after.trim() && nextBlank) editor.setCursor(editor.getCursor().line + 1, 0);
  editor.scrollIntoView(editor.getCursor());
}

function finishDocMedia()
{
  const dialog = document.getElementById('dialog');
  if (dialog && dialog.open) dialog.close();
  // On a phone the keyboard would cover what was just added
  if (editor && window.innerWidth > 768) editor.focus();
}

function pickDocMedia(el)
{
  const alt = document.getElementById('doc-media-alt');
  insertMarkdownBlock(docMediaMarkup(el.dataset.rel, el.dataset.kind, alt ? alt.value.trim() : ''));
  finishDocMedia();
}

function submitDocMedia()
{
  const picker = document.getElementById('doc-media-file');
  const folder = document.getElementById('doc-media-folder');
  const btn = document.getElementById('doc-media-upload-btn');
  const files = picker && picker.files ? Array.from(picker.files) : [];
  if (!files.length)
  {
    showDocMediaProblem('Choose a file first.');
    return false;
  }
  const total = files.reduce(function(sum, f) { return sum + f.size; }, 0);
  if (total > MD_UPLOAD_MAX_BYTES)
  {
    showDocMediaProblem('That is ' + Math.round(total / 1048576) + ' MB: one upload can be ' + (MD_UPLOAD_MAX_BYTES / 1048576) + ' MB at most.');
    return false;
  }
  const data = new FormData();
  data.append('ajaxcall', '1');
  data.append('action', 'upload');
  data.append('folder', folder ? folder.value : '');
  files.forEach(function(f) { data.append('file', f, f.name); });
  try { if (folder) localStorage.setItem(MD_FOLDER_KEY, folder.value.trim()); } catch (e) {}
  if (btn) btn.disabled = true;

  const xhr = new XMLHttpRequest();
  xhr.open('POST', '/docmedia/' + encodePath(currentFileUrl) + '?ajaxcall=1', true);
  xhr.upload.onprogress = function(e)
  {
    if (btn && e.lengthComputable) btn.textContent = 'Uploading ' + Math.round(e.loaded / e.total * 100) + '%';
  };
  xhr.onreadystatechange = function()
  {
    if (xhr.readyState !== 4) return;
    if (xhr.status === 200 && xhr.responseXML)
    {
      alertContents(xhr);
      return;
    }
    resetDocMediaButton();
    showDocMediaProblem('The upload failed' + (xhr.status ? ' (' + xhr.status + ')' : '') + '.');
  };
  xhr.send(data);
  return false;
}

function resetDocMediaButton()
{
  const btn = document.getElementById('doc-media-upload-btn');
  if (!btn) return;
  btn.disabled = false;
  btn.textContent = 'Upload and add';
}

// Called by docmedia.jsp with what was saved and, when some files were refused, why
function onDocMediaSaved(saved, problem)
{
  const alt = document.getElementById('doc-media-alt');
  const description = alt ? alt.value.trim() : '';
  saved.forEach(function(item) { insertMarkdownBlock(docMediaMarkup(item.rel, item.kind, description)); });
  if (saved.length) refreshTreeExplorer();
  resetDocMediaButton();
  if (problem) showDocMediaProblem(problem);
  else finishDocMedia();
}

// ----- The width of the side panes -----
// Dragged at their inner edges, or with the arrow keys; a double click brings the usual width back. Kept in this browser
const PANE_KEY = 'aether.panes';
const PANE_LIMITS = { files: [170, 560, 250], chat: [260, 900, 350] };

function setPaneWidth(name, width, keep)
{
  const limit = PANE_LIMITS[name];
  const other = name === 'files' ? 'chat' : 'files';
  const room = window.innerWidth - (parseInt(document.documentElement.style.getPropertyValue('--' + other + '-width'), 10) || PANE_LIMITS[other][2]) - 320;
  const now = Math.round(Math.max(limit[0], Math.min(limit[1], room, width)));
  document.documentElement.style.setProperty('--' + name + '-width', now + 'px');
  const bar = document.querySelector('.splitter[data-pane="' + name + '"]');
  if (bar) bar.setAttribute('aria-valuenow', now);
  if (!keep) return;
  try
  {
    const saved = JSON.parse(localStorage.getItem(PANE_KEY) || '{}');
    saved[name] = now;
    localStorage.setItem(PANE_KEY, JSON.stringify(saved));
  }
  catch (e) {}
  if (editor) editor.refresh();
}

document.addEventListener('DOMContentLoaded', function()
{
  let saved = {};
  try { saved = JSON.parse(localStorage.getItem(PANE_KEY)) || {}; } catch (e) {}
  document.querySelectorAll('.splitter').forEach(function(bar)
  {
    const name = bar.dataset.pane;
    const pane = document.getElementById('pane-' + name);
    const way = name === 'files' ? 1 : -1;
    if (saved[name]) setPaneWidth(name, saved[name], false);
    bar.addEventListener('pointerdown', function(e)
    {
      const from = e.clientX, width = pane.offsetWidth;
      e.preventDefault();
      bar.setPointerCapture(e.pointerId);
      bar.classList.add('dragging');
      const move = function(m) { setPaneWidth(name, width + (m.clientX - from) * way, false); };
      const end = function(m)
      {
        bar.removeEventListener('pointermove', move);
        bar.removeEventListener('pointerup', end);
        bar.removeEventListener('pointercancel', end);
        bar.classList.remove('dragging');
        setPaneWidth(name, pane.offsetWidth, true);
      };
      bar.addEventListener('pointermove', move);
      bar.addEventListener('pointerup', end);
      bar.addEventListener('pointercancel', end);
    });
    bar.addEventListener('dblclick', function() { setPaneWidth(name, PANE_LIMITS[name][2], true); });
    bar.addEventListener('keydown', function(e)
    {
      if (e.key !== 'ArrowLeft' && e.key !== 'ArrowRight') return;
      e.preventDefault();
      setPaneWidth(name, pane.offsetWidth + (e.key === 'ArrowRight' ? 20 : -20) * way, true);
    });
  });
});

// ----- The start page: what the editor pane shows while no file is open -----
function renderStartPage()
{
  const panel = document.getElementById('panel');
  if (!panel || currentFileUrl || document.body.classList.contains('logged-out')) return;
  // The login and setup pages use the same place
  if (panel.firstElementChild && !panel.querySelector('.start-page')) return;
  panel.textContent = '';
  const page = document.createElement('div');
  page.className = 'start-page';
  const add = function(tag, text, cls)
  {
    const el = document.createElement(tag);
    el.textContent = text;
    if (cls) el.className = cls;
    page.appendChild(el);
    return el;
  };
  const row = document.createElement('div');
  row.className = 'start-actions';
  const action = function(text, run, title)
  {
    const b = document.createElement('button');
    b.type = 'button';
    b.className = 'p-btn';
    b.textContent = text;
    if (title) b.title = title;
    b.onclick = run;
    row.appendChild(b);
  };
  const storages = document.querySelectorAll('#menu li.tree-provider').length;
  if (!storages)
  {
    add('h2', 'Connect your files');
    add('p', 'Aether works on files where they are: on a server over SSH, in Google Drive or in Dropbox. Connect one to begin.');
    action('Add storage', function() { showDialog('provider', ''); });
  }
  else if (!window.workingDir)
  {
    add('h2', 'Choose a project folder');
    add('p', 'Double-click a folder in the explorer, or choose "Set Work Dir" in its ⋮ menu. The AI then works in that folder, and it keeps its chats there.');
    action('Open a file…', openQuickOpen, 'Ctrl+P');
  }
  else
  {
    add('h2', pathName(window.workingDir));
    add('p', 'Open a file on the left, or tell the AI what to do.');
    action('Open a file…', openQuickOpen, 'Ctrl+P');
    action('New file', createNewFile);
    action('Upload files', function() { chooseUpload(); });
  }
  const models = document.getElementById('model-select');
  const settings = Array.from(document.querySelectorAll('#profile-dropdown .dropdown-item')).some(function(d) { return d.textContent === 'Settings'; });
  if (models && !models.options.length && settings) action('Connect an AI model…', showSettings, 'Any server that speaks the OpenAI protocol, Ollama on this computer for one');
  page.appendChild(row);
  const recent = recentFiles().slice(0, 8);
  if (recent.length)
  {
    add('h3', 'Recently open');
    const list = document.createElement('div');
    recent.forEach(function(url)
    {
      const b = document.createElement('button');
      b.type = 'button';
      b.className = 'search-hit';
      b.appendChild(document.createTextNode('📄 ' + pathName(url)));
      const small = document.createElement('small');
      small.textContent = ' ' + pathDir(url);
      b.appendChild(small);
      b.onclick = function() { openFile(url); };
      list.appendChild(b);
    });
    page.appendChild(list);
  }
  panel.appendChild(page);
}

// ----- Working by keyboard -----
// Things that react to a click but are no buttons are made to act like ones
function usable(el, label)
{
  if (!el) return el;
  el.tabIndex = 0;
  el.setAttribute('role', 'button');
  if (label) el.setAttribute('aria-label', label);
  return el;
}

document.addEventListener('keydown', function(e)
{
  const el = e.target;
  if ((e.key !== 'Enter' && e.key !== ' ') || !el || !el.getAttribute || el.getAttribute('role') !== 'button' || ['BUTTON', 'A', 'INPUT'].indexOf(el.tagName) >= 0) return;
  e.preventDefault();
  el.click();
});

// The explorer: arrows move and open, Enter opens, Space ticks, F2 renames, Delete deletes, Shift+F10 is the ⋮ menu
function treeRows()
{
  return Array.from(document.querySelectorAll('#menu li')).filter(function(li) { return li.offsetParent; });
}

function focusTreeRow(li)
{
  if (!li) return;
  document.querySelectorAll('#menu li[tabindex="0"]').forEach(function(el) { el.tabIndex = -1; });
  li.tabIndex = 0;
  li.focus({ preventScroll: true });
  li.scrollIntoView({ block: 'nearest' });
}

document.addEventListener('DOMContentLoaded', function()
{
  const tree = document.getElementById('menu');
  if (!tree) return;
  tree.addEventListener('focus', function() { focusTreeRow(tree.querySelector('li.opened') || tree.querySelector('li.selected') || treeRows()[0]); });
  tree.addEventListener('focusin', function(e) { tree.tabIndex = e.target === tree ? 0 : -1; });
  tree.addEventListener('focusout', function(e) { if (!tree.contains(e.relatedTarget)) tree.tabIndex = 0; });
  tree.addEventListener('keydown', function(e)
  {
    const li = e.target.tagName === 'LI' ? e.target : null;
    if (!li || e.ctrlKey || e.metaKey || e.altKey) return;
    const rows = treeRows();
    const at = rows.indexOf(li);
    const folder = li.dataset.type != 3;
    const open = folder && !li.classList.contains('collapsed');
    if (e.key === 'ArrowDown') focusTreeRow(rows[at + 1]);
    else if (e.key === 'ArrowUp') focusTreeRow(rows[at - 1]);
    else if (e.key === 'Home') focusTreeRow(rows[0]);
    else if (e.key === 'End') focusTreeRow(rows[rows.length - 1]);
    else if (e.key === 'ArrowRight')
    {
      if (folder && !open) reloadTreeFolder(li);
      else if (open) focusTreeRow(rows[at + 1]);
    }
    else if (e.key === 'ArrowLeft')
    {
      if (open) toggleFolder(li);
      else focusTreeRow(li.parentElement.tagName === 'UL' ? li.parentElement.previousElementSibling : null);
    }
    else if (e.key === 'Enter')
    {
      if (folder && open) toggleFolder(li);
      else if (folder) reloadTreeFolder(li);
      else li.click();
    }
    else if (e.key === ' ' && li.querySelector('.ctx-toggle')) li.querySelector('.ctx-toggle').click();
    else if ((e.key === 'F10' && e.shiftKey) || e.key === 'ContextMenu')
    {
      const kebab = li.querySelector('.tree-kebab');
      if (kebab) showItemMenu(e, kebab);
      const first = document.querySelector('#item-menu .dropdown-item');
      if (first) first.focus();
    }
    else if (e.key === 'F2' && li.dataset.type != 1) showRenameDialog(li.dataset.url, li.getAttribute('title'));
    else if (e.key === 'Delete' && li.dataset.type != 1) askDelete(li);
    else return;
    e.preventDefault();
    e.stopPropagation();
  });
});

// What the explorer's rows are is said to screen readers; its rows are written by the server and by buildTreeItem
function describeTree()
{
  document.querySelectorAll('#menu ul:not([role])').forEach(function(ul) { ul.setAttribute('role', 'group'); });
  document.querySelectorAll('#menu li:not([role])').forEach(function(li)
  {
    li.setAttribute('role', 'treeitem');
    li.tabIndex = -1;
    const tick = li.querySelector('.ctx-toggle');
    if (tick)
    {
      tick.tabIndex = -1;
      tick.setAttribute('aria-label', 'Tick ' + (li.getAttribute('title') || ''));
    }
    const kebab = li.querySelector('.tree-kebab');
    if (kebab) kebab.setAttribute('aria-hidden', 'true');
    li.querySelectorAll('img').forEach(function(img) { img.alt = ''; });
  });
  document.querySelectorAll('#menu li.tree-folder, #menu li.tree-provider').forEach(function(li)
  {
    const open = String(!li.classList.contains('collapsed'));
    if (li.getAttribute('aria-expanded') !== open) li.setAttribute('aria-expanded', open);
  });
}

// ----- Mobile: the visible height -----
// 100vh on iOS is the height with every browser bar hidden. Safari shrinks its bars, but browsers that keep a
// bar on top and another at the bottom (DuckDuckGo) leave less room, so the header or the prompt box fell off
// screen with no way to scroll back. The body takes the height of the visual viewport, the part actually
// visible: outside the browser bars and, while typing, above the keyboard, so the prompt box stays in view even
// in browsers that do not raise the page to the focused field. Whatever the browser scrolled is reset, so the
// layout stays pinned to the top.
function fitAppHeight()
{
  const vv = window.visualViewport;
  const height = Math.round(vv ? Math.min(vv.height, window.innerHeight) : window.innerHeight) + 'px';
  const style = document.documentElement.style, changed = style.getPropertyValue('--app-height') !== height;
  style.setProperty('--app-height', height);
  if (window.scrollY || document.documentElement.scrollTop) window.scrollTo(0, 0);
  // The setup page has fields too, and scrolls: the one with the cursor must not end up below the new edge
  const field = document.activeElement;
  if (changed && field && field.matches('#panel input')) field.scrollIntoView({block: 'nearest'});
}

fitAppHeight();
window.addEventListener('resize', fitAppHeight);
window.addEventListener('orientationchange', function() { setTimeout(fitAppHeight, 300); });
window.addEventListener('pageshow', fitAppHeight);
document.addEventListener('focusout', function() { setTimeout(fitAppHeight, 300); });
if (window.visualViewport)
{
  window.visualViewport.addEventListener('resize', fitAppHeight);
  window.visualViewport.addEventListener('scroll', fitAppHeight);
}

// ----- Mobile: the keyboard follows the pane -----
// The three panes are swiped sideways on a phone, and the keyboard kept typing into whatever had the cursor
// before the swipe. When a text field has focus and another pane snaps into place, focus moves with it: to the
// prompt box on the AI pane, back to the editor (CodeMirror keeps its cursor and selection) on the editor pane.
// With no field focused nothing happens, so a swipe never pops the keyboard up by itself.
let paneFocusTimer = null;

function settlePaneFocus()
{
  if (window.innerWidth > 768) return;
  const workspace = document.getElementById('workspace');
  const active = document.activeElement;
  if (!workspace || !active || active === document.body) return;
  const typing = active.tagName === 'TEXTAREA' || active.tagName === 'INPUT' || active.isContentEditable;
  if (!typing) return;

  let current = null;
  ['pane-files', 'pane-editor', 'pane-chat'].forEach(function(id)
  {
    const pane = document.getElementById(id);
    if (pane && Math.abs(pane.offsetLeft - workspace.scrollLeft) < pane.offsetWidth / 2) current = pane;
  });
  if (!current || current.contains(active)) return;

  if (current.id === 'pane-chat')
  {
    const input = document.getElementById('chat-input');
    if (input) input.focus({ preventScroll: true });
  }
  else if (current.id === 'pane-editor' && editor && !isViewerFile(currentFileUrl))
  {
    const editorCont = document.getElementById('editor-container');
    if (editorCont && !editorCont.classList.contains('hidden')) editor.focus();
    else active.blur();
  }
  else active.blur();
}

document.addEventListener('DOMContentLoaded', function()
{
  const workspace = document.getElementById('workspace');
  if (!workspace) return;
  workspace.addEventListener('scroll', function()
  {
    if (paneFocusTimer) clearTimeout(paneFocusTimer);
    paneFocusTimer = setTimeout(settlePaneFocus, 180);
  }, { passive: true });
});
