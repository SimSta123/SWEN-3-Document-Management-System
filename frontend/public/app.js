// Fetch API: https://developer.mozilla.org/en-US/docs/Web/API/Fetch_API/Using_Fetch
// Use textContent for saved titles and project names, so they are displayed as text.
async function api(path, options = {}) {
  const response = await accountRequest(path, options);
  if (response.status === 401) goToLogin();
  if (!response.ok) {
    const error = new Error("Request failed");
    error.status = response.status;
    throw error;
  }
  if (response.status === 204) return;
  return response.json();
}

function showMessage(element, text, type = "") {
  element.textContent = text;
  element.className = `message ${type}`;
  element.hidden = !text;
}

function requestError(error, fallback) {
  return error.status === 401 || error.status === 403
    ? "You do not have access. Please sign in and try again."
    : fallback;
}

const processingStages = {
  UPLOADING: ["Uploading", "active"],
  QUEUED: ["Queued", "active"],
  OCR: ["OCR", "active"],
  INDEXING: ["Indexing", "active"],
  SUMMARIZING: ["Summary", "active"],
  READY: ["Ready", "ready"],
  OCR_FAILED: ["OCR failed", "failed"],
  INDEX_FAILED: ["Indexing failed", "failed"],
  NO_TEXT: ["No readable text", "failed"],
  SUMMARY_FAILED: ["Summary failed", "failed"],
  UNKNOWN: ["Status unavailable", "neutral"],
  METADATA: ["No PDF", "neutral"],
};

function paintProcessing(badge, stage) {
  const [label, tone] = processingStages[stage] ?? processingStages.UNKNOWN;
  badge.className = "processing-badge " + tone;
  if (badge.textContent !== label) badge.textContent = label;
  return tone === "active";
}

// Poll only while visible documents are processing. A new view invalidates any late response.
function processingPoll(read, update) {
  let timer;
  let revision = 0;
  function schedule(active) {
    clearTimeout(timer);
    const current = ++revision;
    if (!active) return;
    timer = setTimeout(async () => {
      if (document.hidden) {
        schedule(true);
        return;
      }
      try {
        const snapshot = await read();
        if (current === revision) schedule(update(snapshot));
      } catch (error) {
        if (current === revision) schedule(!error.status || error.status >= 500);
      }
    }, 2500);
  }
  return schedule;
}

function addProjectSummary(container, projectId) {
  const path = `/projects/${encodeURIComponent(projectId)}/summary`;
  const previousToggle = container.querySelector(".summary-toggle");
  const wasCollapsed = previousToggle?.dataset.projectId === String(projectId)
    && previousToggle.getAttribute("aria-expanded") === "false";
  const panel = document.createElement("section");
  panel.className = "project-summary";
  const header = document.createElement("div");
  header.className = "project-summary-header";
  const heading = document.createElement("h2");
  const toggle = document.createElement("button");
  toggle.type = "button";
  toggle.className = "summary-toggle";
  toggle.dataset.projectId = projectId;
  toggle.setAttribute("aria-controls", "project-summary-body");
  toggle.textContent = "AI project summary";
  heading.append(toggle);

  const button = document.createElement("button");
  button.type = "button";
  button.className = "button quiet summary-action";
  button.disabled = true;
  const buttonLabel = document.createElement("span");
  button.append(icon("refresh"), buttonLabel);

  function setAction(label) {
    buttonLabel.textContent = label;
    button.setAttribute("aria-label", label + " AI summary");
  }
  setAction("Generate");

  const status = document.createElement("p");
  status.setAttribute("role", "status");
  showMessage(status, "Loading summary…");
  const output = document.createElement("p");
  output.className = "project-summary-text";
  output.hidden = true;

  const body = document.createElement("div");
  body.id = "project-summary-body";
  body.append(output, status);
  function setExpanded(expanded) {
    toggle.setAttribute("aria-expanded", String(expanded));
    body.hidden = !expanded;
  }
  setExpanded(!wasCollapsed);
  header.append(heading, button);
  panel.append(header, body);
  container.replaceChildren(panel);

  let loading = false;
  let active = false;
  let pollTimer;

  function showState(state) {
    active = state.status === "WAITING" || state.status === "QUEUED";
    output.textContent = state.summary ?? "";
    output.hidden = !state.summary;
    setAction(state.status === "FAILED" ? "Retry" : state.summary ? "Regenerate" : "Generate");
    button.disabled = active || state.totalDocuments === 0;

    if (state.status === "WAITING") {
      showMessage(status, `${state.readyDocuments} of ${state.totalDocuments} PDF summaries ready.`);
    } else if (state.status === "QUEUED") {
      showMessage(status, "Generating the project summary…");
    } else if (state.status === "FAILED") {
      const message = state.readyDocuments === 0
        ? "No file summaries are available. Add a readable PDF and retry."
        : "Could not generate the project summary. You can retry.";
      showMessage(status, message, "error");
    } else {
      showMessage(status, state.summary ? "" : state.totalDocuments === 0
        ? "Add a PDF to generate a summary."
        : "No AI summary yet.");
    }
  }

  async function load(method = "GET") {
    clearTimeout(pollTimer);
    if (loading || !panel.isConnected) return;

    loading = true;
    button.disabled = true;
    if (method === "POST") showMessage(status, "Starting the project summary…");

    try {
      showState(await api(path, { method }));
    } catch (error) {
      active = active && method === "GET" && (!error.status || error.status >= 500);
      button.disabled = active;
      const fallback = active
        ? "Could not refresh the project summary. Retrying…"
        : "Could not load or start the project summary. Try again.";
      showMessage(status, requestError(error, fallback), "error");
    } finally {
      loading = false;
      if (active && panel.isConnected) pollTimer = setTimeout(load, 3000);
    }
  }

  toggle.addEventListener("click", () => setExpanded(body.hidden));
  button.addEventListener("click", () => {
    setExpanded(true);
    load("POST");
  });
  load();
}


function viewUrl(view) {
  return view === "all" ? "/" : "/?project=" + encodeURIComponent(view);
}

function icon(name) {
  const svgNamespace = "http://www.w3.org/2000/svg";
  const svg = document.createElementNS(svgNamespace, "svg");
  const use = document.createElementNS(svgNamespace, "use");
  svg.setAttribute("class", "icon " + name + "-icon");
  svg.setAttribute("aria-hidden", "true");
  use.setAttribute("href", "/icons.svg#" + name);
  svg.append(use);
  return svg;
}

function showDragPreview(transfer, glyph, title) {
  const card = document.createElement("div");
  card.className = "drag-preview";
  card.setAttribute("aria-hidden", "true");
  const label = document.createElement("span");
  label.className = "drag-preview-label";
  label.textContent = title;
  card.append(glyph.cloneNode(true), label);
  document.body.append(card);
  transfer.setDragImage(card, card.offsetWidth / 2, card.offsetHeight / 2);
  requestAnimationFrame(() => card.remove());
}

// Keep the full path and ancestor IDs together for navigation and destination pickers.
function projectHierarchy(records) {
  const children = new Map();
  for (const project of records) {
    const parent = project.parentId ?? null;
    if (!children.has(parent)) children.set(parent, []);
    children.get(parent).push(project);
  }
  const ordered = [];
  function visit(parent, ancestors, prefix) {
    for (const project of children.get(parent) ?? []) {
      const path = prefix ? prefix + " › " + project.name : project.name;
      ordered.push({ ...project, path, parentPath: prefix, ancestors, hasChildren: children.has(project.id) });
      visit(project.id, [...ancestors, project.id], path);
    }
  }
  visit(null, [], "");
  return ordered;
}

function startDashboard() {
  const libraryLinks = document.querySelector("#library-links");
  const projectLinks = document.querySelector("#project-links");
  const projectInformation = document.querySelector("#project-information");
  const libraryStatus = document.querySelector("#library-status");
  const rows = document.querySelector("#document-rows");
  const refresh = document.querySelector("#refresh");
  const search = document.querySelector("#search-term");
  const deleteProjectButton = document.querySelector("#delete-project");
  const uploadDialog = document.querySelector("#upload-dialog");
  const projectDialog = document.querySelector("#project-dialog");
  const projectIconButton = document.querySelector("#edit-project-icon");
  const projectIconDialog = document.querySelector("#project-icon-dialog");
  const projectIconOptions = document.querySelector("#project-icon-options");
  const projectIconStatus = document.querySelector("#project-icon-status");
  const moveDialog = document.querySelector("#move-dialog");
  const uploadForm = document.querySelector("#upload-form");
  const pdfInput = document.querySelector("#pdf-file");
  const projectForm = document.querySelector("#project-form");
  const uploadButton = document.querySelector("#upload-button");
  const createProjectButton = document.querySelector("#create-project");
  const uploadStatus = document.querySelector("#upload-status");
  const projectStatus = document.querySelector("#project-status");
  const moveStatus = document.querySelector("#move-status");

  let view = new URLSearchParams(window.location.search).get("project") || "all";
  let term = "";
  let projects = [];
  let loadVersion = 0;
  let draggedDocument = null;
  let moving = false;
  const unassignedFolder = { id: null, name: "Unassigned" };
  let projectsLoaded = false;
  const collapseKey = "paperless.collapsedProjects";
  let collapsed = new Set();
  try {
    collapsed = new Set(JSON.parse(sessionStorage.getItem(collapseKey) ?? "[]"));
  } catch { /* The tree also works without browser storage. */ }
  let revealedProject;
  const projectMoveButton = document.querySelector("#open-project-move");
  const projectMoveDialog = document.querySelector("#project-move-dialog");
  const moveParent = document.querySelector("#project-move-parent");
  const createParent = document.querySelector("#project-parent");

  function parentOptions(picker, movingProject, defaultId) {
    const maxSubprojectLevels = 2;
    const branchHeight = movingProject ? projects.reduce((height, project) => {
      const index = project.ancestors.indexOf(movingProject.id);
      return index < 0 ? height : Math.max(height, project.ancestors.length - index);
    }, 0) : 0;
    const eligible = projects.filter(project =>
      project.ancestors.length + 1 + branchHeight <= maxSubprojectLevels &&
      project.id !== movingProject?.id && !project.ancestors.includes(movingProject?.id));
    const folders = [{ id: null, name: "Top level" }, ...eligible];
    renderDestinations(picker, folders, eligible.some(p => p.id === defaultId) ? defaultId : null,
      { currentId: movingProject ? movingProject.parentId ?? null : undefined });
  }

  function destinations() {
    return [unassignedFolder, ...projects];
  }

  function renderDestinations(picker, folders, selectedId, { onMove, currentId } = {}) {
    const list = picker.querySelector(".destination-list");
    list.replaceChildren();
    for (const folder of folders) {
      const row = document.createElement(onMove ? "button" : "label");
      row.className = "folder-link destination-row";
      row.title = folder.path ?? folder.name;
      row.style.setProperty("--depth", folder.ancestors?.length ?? 0);
      const name = document.createElement("span");
      name.className = "folder-name";
      name.textContent = folder.name;
      if (folder.parentPath) {
        const trail = document.createElement("small");
        trail.className = "destination-trail";
        trail.textContent = folder.parentPath;
        name.append(trail);
      }
      row.append(projectIcon(folder.id), name);
      const isCurrent = folder.id === currentId;
      if (isCurrent) {
        const current = document.createElement("span");
        current.className = "destination-current";
        current.textContent = "Current";
        row.append(current);
      }
      const accessibleName = row.title + (isCurrent ? " (current)" : "");
      if (onMove) {
        row.type = "button";
        row.disabled = isCurrent;
        row.setAttribute("aria-label", accessibleName);
        row.addEventListener("click", () => onMove(folder));
      } else {
        const radio = document.createElement("input");
        radio.type = "radio";
        radio.name = "destination";
        radio.value = folder.id ?? "";
        radio.checked = folder.id === selectedId;
        radio.setAttribute("aria-label", accessibleName);
        row.append(radio);
      }
      list.append(row);
    }
    list.scrollTop = 0;
  }

  function selectedDestination(picker) {
    return picker.querySelector("input:checked");
  }

  function showDestinationForm(dialog, picker) {
    dialog.showModal();
    const row = selectedDestination(picker).closest(".destination-row");
    const list = row.parentElement;
    const overflow = row.getBoundingClientRect().bottom - list.getBoundingClientRect().bottom;
    if (overflow > 0) list.scrollTop += overflow;
  }

  function selectView(next) {
    view = next;
    term = "";
    search.value = "";
    window.history.replaceState(null, "", viewUrl(view));
  }

  function removeDropHighlights() {
    document.querySelectorAll(".folder-link.drop-target").forEach(link => link.classList.remove("drop-target"));
  }

  function projectEmojiKey(id) {
    return "paperless.projectEmoji." + id;
  }

  function readProjectEmoji(id) {
    try {
      return localStorage.getItem(projectEmojiKey(id)) ?? "";
    } catch {
      return "";
    }
  }

  function projectIcon(id) {
    return projectGlyph(id == null ? "" : readProjectEmoji(id));
  }

  function projectGlyph(emoji) {
    if (!emoji) return icon("folder");
    const glyph = document.createElement("span");
    glyph.className = "project-emoji";
    glyph.setAttribute("aria-hidden", "true");
    glyph.textContent = emoji;
    return glyph;
  }

  function folderLink(name, target, count, folderIcon) {
    const link = document.createElement("a");
    link.href = viewUrl(target);
    link.className = "folder-link";
    if (String(target) === view) link.setAttribute("aria-current", "page");

    const label = document.createElement("span");
    label.className = "folder-name";
    label.textContent = name;
    const total = document.createElement("span");
    total.className = "folder-count";
    total.textContent = count;
    link.append(folderIcon, label, total);
    link.addEventListener("dragstart", event => {
      showDragPreview(event.dataTransfer, link.firstElementChild, name);
    });
    return link;
  }

  function renderFolders(allRecords) {
    const unassigned = allRecords.filter(record => record.projectId == null).length;
    const unassignedLink = folderLink(unassignedFolder.name, "unassigned", unassigned, icon("folder"));
    enableDrop(unassignedLink, unassignedFolder);
    libraryLinks.replaceChildren(
      folderLink("All documents", "all", allRecords.length, icon("library")),
      unassignedLink,
    );
    projectLinks.replaceChildren();
    const groups = new Map([[null, projectLinks]]);
    const selected = projects.find(p => String(p.id) === view);
    if (selected && revealedProject !== selected.id) {
      selected.ancestors.forEach(id => collapsed.delete(id));
    }
    revealedProject = selected?.id;
    for (const project of projects) {
      const count = allRecords.filter(record => record.projectId === project.id).length;
      const link = folderLink(project.name, project.id, count, projectIcon(project.id));
      enableDrop(link, project);
      const group = groups.get(project.parentId ?? null);
      const row = document.createElement("div");
      row.className = "project-tree-row";
      row.append(link);
      group.append(row);
      if (project.hasChildren) {
        const children = document.createElement("div");
        children.className = "project-children";
        children.id = "children-" + project.id;
        groups.set(project.id, children);
        group.append(children);
        const toggle = document.createElement("button");
        toggle.type = "button";
        toggle.className = "project-disclosure";
        toggle.setAttribute("aria-controls", children.id);
        function setCollapsed(value) {
          children.hidden = value;
          toggle.setAttribute("aria-expanded", String(!value));
          toggle.setAttribute("aria-label", (value ? "Expand " : "Collapse ") + project.name);
        }
        setCollapsed(collapsed.has(project.id));
        toggle.addEventListener("click", () => {
          if (children.hidden) collapsed.delete(project.id);
          else collapsed.add(project.id);
          try { sessionStorage.setItem(collapseKey, JSON.stringify([...collapsed])); } catch { /* Optional. */ }
          setCollapsed(collapsed.has(project.id));
        });
        row.prepend(toggle);
      }
    }
  }

  function enableDrop(link, folder) {
    link.addEventListener("dragover", event => {
      if (!draggedDocument || moving || draggedDocument.projectId === folder.id) return;
      event.preventDefault();
      event.dataTransfer.dropEffect = "move";
      removeDropHighlights();
      link.classList.add("drop-target");
    });
    link.addEventListener("dragleave", event => {
      if (!link.contains(event.relatedTarget)) link.classList.remove("drop-target");
    });
    link.addEventListener("drop", event => {
      event.preventDefault();
      const record = draggedDocument;
      draggedDocument = null;
      removeDropHighlights();
      if (record) moveDocument(record, folder);
    });
  }

  function folderName(record) {
    return projects.find(project => project.id === record.projectId)?.path ?? unassignedFolder.name;
  }

  const listBadges = new Map();
  const pollList = processingPoll(() => api("/documents"), records => {
    let active = false;
    for (const record of records) {
      const badge = listBadges.get(record.id);
      if (badge && paintProcessing(badge, record.processingStatus ?? "METADATA")) active = true;
    }
    return active;
  });

  function renderFiles(records) {
    listBadges.clear();
    let active = false;
    rows.replaceChildren();
    for (const record of records) {
      const row = document.createElement("li");
      row.className = "file-row";

      const file = document.createElement("a");
      const params = new URLSearchParams({ id: record.id });
      if (view !== "all") params.set("project", view);
      file.href = "/document.html?" + params;
      file.className = "file-link";
      file.draggable = true;
      file.addEventListener("dragstart", event => {
        draggedDocument = record;
        event.dataTransfer.effectAllowed = "move";
        event.dataTransfer.setData("text/plain", String(record.id));
        showDragPreview(event.dataTransfer, file.firstElementChild, record.title);
        row.classList.add("is-dragging");
      });
      file.addEventListener("dragend", () => {
        draggedDocument = null;
        row.classList.remove("is-dragging");
        removeDropHighlights();
      });

      const name = document.createElement("span");
      name.className = "file-name";
      name.textContent = record.title;
      file.append(icon("pdf"), name);

      const project = document.createElement("span");
      project.className = "file-project";
      project.textContent = folderName(record);
      const move = document.createElement("button");
      move.type = "button";
      move.className = "button quiet icon-button file-move";
      move.title = "Move document";
      move.setAttribute("aria-label", "Move " + record.title);
      move.append(icon("move"));
      move.disabled = record.projectId == null && projects.length === 0;
      move.addEventListener("click", () => openMoveDialog(record));

      const badge = document.createElement("span");
      if (paintProcessing(badge, record.processingStatus ?? "METADATA")) active = true;
      listBadges.set(record.id, badge);
      row.append(file, project, badge, move);
      rows.append(row);
    }
    pollList(active);
  }

  function renderLibrary(allRecords, records) {
    const selected = projects.find(project => String(project.id) === view);
    if (view !== "all" && view !== "unassigned" && !selected) selectView("all");
    renderFolders(allRecords);

    const visible = records.filter(record => {
      if (selected) return record.projectId === selected.id;
      if (view === "unassigned") return record.projectId == null;
      return true;
    });
    document.querySelector("#library-title").textContent =
      selected?.name ?? (view === "unassigned" ? "Unassigned" : "All documents");
    projectIconButton.hidden = !selected;
    if (selected) projectIconButton.replaceChildren(projectIcon(selected.id));
    const description = selected?.description ?? "";
    document.querySelector("#project-description-text").textContent = description;
    document.querySelector("#project-description-view").hidden = !description;
    if (selected) addProjectSummary(projectInformation, selected.id);
    else projectInformation.replaceChildren();

    const count = document.querySelector("#library-count");
    const countParent = document.querySelector(selected ? "#document-list-heading" : "#library-heading");
    if (count.parentElement !== countParent) countParent.append(count);
    const countLabel = term ? "search result" : "document";
    count.textContent = visible.length + " " + countLabel + (visible.length === 1 ? "" : "s");
    deleteProjectButton.hidden = !selected;
    projectMoveButton.hidden = !selected;

    renderFiles(visible);
    document.querySelector("#document-list").hidden = !visible.length;
    document.querySelector("#empty-view").hidden = Boolean(visible.length);
    document.querySelector("#empty-upload").hidden = Boolean(term);
    document.querySelector("#empty-text").textContent = term ? "No documents match this search."
      : selected ? "This project is empty. Upload a PDF or move one here from the library."
      : "No documents here yet.";
  }

  async function loadLibrary() {
    const version = ++loadVersion;
    refresh.disabled = true;
    try {
      const allDocuments = api("/documents");
      const [allRecords, fetchedProjects, records] = await Promise.all([
        allDocuments,
        api("/projects"),
        term ? api("/documents?search=" + encodeURIComponent(term)) : allDocuments,
      ]);
      if (version !== loadVersion) return;
      projects = projectHierarchy(fetchedProjects);
      projectsLoaded = true;
      renderLibrary(allRecords, records);
      return true;
    } catch (error) {
      if (version === loadVersion) {
        showMessage(libraryStatus, requestError(error, "Could not load the library. Select Refresh to try again."), "error");
      }
      return false;
    } finally {
      if (version === loadVersion) refresh.disabled = false;
    }
  }

  function openMoveDialog(record) {
    const options = document.querySelector("#move-options");
    document.querySelector("#move-document-title").textContent = record.title;
    document.querySelector("#move-source").textContent = folderName(record);
    showMessage(moveStatus, "");
    renderDestinations(options, destinations(), null, {
      currentId: record.projectId ?? null, onMove: folder => moveDocument(record, folder),
    });
    moveDialog.showModal();
  }

  async function moveDocument(record, folder) {
    if (moving || record.projectId === folder.id) return;
    moving = true;
    const fromDialog = moveDialog.open;
    const status = fromDialog ? moveStatus : libraryStatus;
    moveDialog.toggleAttribute("data-busy", true);
    showMessage(status, "");
    try {
      if (folder.id == null) {
        await api("/documents/" + record.id + "/project", { method: "DELETE" });
      } else {
        await api("/projects/" + folder.id + "/documents/" + record.id, { method: "PUT" });
      }
      const loaded = await loadLibrary();
      if (loaded) showMessage(libraryStatus, "Moved to " + (folder.path ?? folder.name) + ".", "success");
      if (fromDialog) {
        moveDialog.close();
        document.querySelector("#library-title").focus({ preventScroll: true });
      }
    } catch (error) {
      const message = folder.id == null && (error.status === 404 || error.status === 405)
        ? "Could not move to Unassigned. Refresh the library and check that the backend is up to date."
        : "Could not move the document. Try again.";
      showMessage(status, requestError(error, message), "error");
    } finally {
      moveDialog.removeAttribute("data-busy");
      moving = false;
    }
  }

  for (const dialog of document.querySelectorAll("dialog")) {
    dialog.querySelector("[data-close]").addEventListener("click", () => {
      if (!dialog.hasAttribute("data-busy")) dialog.close();
    });
    dialog.addEventListener("cancel", event => {
      if (dialog.hasAttribute("data-busy")) event.preventDefault();
    });
  }

  const uploadResults = document.querySelector("#upload-results");
  const closeUpload = uploadDialog.querySelector("[data-close]");
  const uploadDestination = document.querySelector("#upload-destination");

  async function openUpload() {
    if (!projectsLoaded && !await loadLibrary()) return;
    if (uploadDialog.open) return;
    uploadForm.reset();
    const selected = projects.find(project => String(project.id) === view);
    renderDestinations(uploadDestination, destinations(), selected?.id ?? null);
    updateFilePicker();
    showDestinationForm(uploadDialog, uploadDestination);
  }

  function updateFilePicker() {
    const files = Array.from(pdfInput.files);
    uploadResults.replaceChildren();
    for (const file of files) {
      const row = document.createElement("li");
      const name = document.createElement("span");
      name.textContent = file.name;
      name.title = file.name;
      const status = document.createElement("span");
      status.className = "muted";
      status.textContent = "Selected";
      row.append(name, status);
      uploadResults.append(row);
    }
    uploadResults.hidden = !files.length;
    uploadButton.disabled = !files.length;
    closeUpload.textContent = "Cancel";
    document.querySelector("#choose-pdf-label").textContent = files.length ? "Change selection" : "Choose PDFs";
    showMessage(uploadStatus, "");
  }

  pdfInput.addEventListener("change", updateFilePicker);
  document.querySelector("#open-upload").addEventListener("click", openUpload);
  document.querySelector("#empty-upload").addEventListener("click", openUpload);
  document.querySelector("#open-project").addEventListener("click", async () => {
    if (!projectsLoaded && !await loadLibrary()) return;
    const selected = projects.find(p => String(p.id) === view);
    parentOptions(createParent, null, selected?.ancestors.length === 2 ? selected.parentId : selected?.id);
    showMessage(projectStatus, "");
    showDestinationForm(projectDialog, createParent);
  });
  function saveProjectIcon(emoji) {
    try {
      if (emoji) localStorage.setItem(projectEmojiKey(view), emoji);
      else localStorage.removeItem(projectEmojiKey(view));
    } catch {
      showMessage(projectIconStatus, "Could not save the project icon in this browser.", "error");
      return;
    }
    projectIconButton.replaceChildren(projectIcon(view));
    projectLinks.querySelector('[aria-current="page"]')?.firstElementChild.replaceWith(projectIcon(view));
    projectIconDialog.close();
  }

  const projectIconChoices = [
    ["", "Default folder"],
    ["📚", "Books"], ["🎓", "Graduation cap"], ["📝", "Notes"], ["📅", "Calendar"],
    ["💻", "Laptop"], ["💼", "Briefcase"], ["🏠", "Home"], ["⭐", "Star"],
    ["🎨", "Art palette"], ["🧪", "Test tube"], ["🔬", "Microscope"], ["🔧", "Wrench"],
    ["🧩", "Puzzle piece"], ["⚙️", "Gear"], ["💡", "Light bulb"], ["🎯", "Target"],
    ["📊", "Bar chart"], ["💰", "Money bag"], ["🧾", "Receipt"], ["📦", "Package"],
    ["🚀", "Rocket"], ["🗺️", "Map"], ["✈️", "Airplane"], ["🚗", "Car"],
    ["🌍", "Globe"], ["🌿", "Herb"], ["🌙", "Moon"], ["☀️", "Sun"],
    ["🏔️", "Mountain"], ["📷", "Camera"], ["🎵", "Music note"],
  ];
  for (const [emoji, label] of projectIconChoices) {
    const button = document.createElement("button");
    button.type = "button";
    button.className = "button quiet";
    button.value = emoji;
    button.title = label;
    button.setAttribute("aria-label", label);
    button.append(projectGlyph(emoji));
    button.addEventListener("click", () => saveProjectIcon(emoji));
    projectIconOptions.append(button);
  }
  projectIconButton.addEventListener("click", () => {
    const emoji = readProjectEmoji(view);
    for (const button of projectIconOptions.children) {
      button.setAttribute("aria-pressed", String(button.value === emoji));
    }
    showMessage(projectIconStatus, "");
    projectIconDialog.showModal();
    const selected = projectIconOptions.querySelector('[aria-pressed="true"]');
    (selected ?? projectIconOptions.firstElementChild).focus();
  });

  uploadForm.addEventListener("submit", async event => {
    event.preventDefault();
    if (uploadButton.disabled) return;
    const files = Array.from(pdfInput.files);
    if (!files.length) return;
    const destination = selectedDestination(uploadDestination);
    const projectId = destination.value;
    const destinationName = destination.closest("label").title;
    let uploaded = 0;
    uploadDestination.disabled = true;
    uploadButton.disabled = true;
    pdfInput.disabled = true;
    closeUpload.disabled = true;
    uploadDialog.setAttribute("data-busy", "");
    try {
      for (const [index, file] of files.entries()) {
        const status = uploadResults.children[index].lastElementChild;
        showMessage(uploadStatus, `Uploading ${index + 1} of ${files.length}.`);
        paintProcessing(status, "UPLOADING");
        try {
          if (!file.size || file.size > 10 * 1024 * 1024) {
            status.className = "upload-error";
            status.textContent = file.size ? "Too large (10 MiB limit)" : "Empty file";
            continue;
          }
          const data = new FormData();
          data.append("file", file);
          if (projectId) data.append("projectId", projectId);
          await api("/documents", { method: "POST", body: data });
          status.className = "upload-success";
          status.textContent = "Uploaded";
          uploaded++;
        } catch (error) {
          if (error.status === 401) return;
          const message = error.status === 400 || error.status === 413 ? "Invalid PDF or exceeds the size limit"
            : error.status === 404 ? "Project unavailable"
            : "Upload unconfirmed. Check the library before retrying.";
          status.className = "upload-error";
          status.textContent = requestError(error, message);
        }
      }
    } finally {
      uploadDialog.removeAttribute("data-busy");
      pdfInput.value = "";
      pdfInput.disabled = false;
      uploadDestination.disabled = false;
      closeUpload.disabled = false;
      closeUpload.textContent = "Done";
      document.querySelector("#choose-pdf-label").textContent = "Choose more PDFs";
    }
    const complete = uploaded === files.length;
    if (complete) {
      uploadDialog.close();
    } else {
      showMessage(uploadStatus, `${uploaded} of ${files.length} uploaded.`, "error");
      closeUpload.focus();
    }
    if (uploaded && await loadLibrary() && complete) {
      const noun = uploaded === 1 ? "PDF" : "PDFs";
      showMessage(libraryStatus, `${uploaded} ${noun} uploaded to ${destinationName}.`, "success");
    }
  });

  projectForm.addEventListener("submit", async event => {
    event.preventDefault();
    if (createProjectButton.disabled) return;
    const name = document.querySelector("#project-name").value.trim();
    const description = document.querySelector("#project-description").value.trim();
    if (!name) {
      showMessage(projectStatus, "Enter a project name.", "error");
      document.querySelector("#project-name").focus();
      return;
    }
    createProjectButton.disabled = true;
    projectDialog.toggleAttribute("data-busy", true);
    showMessage(projectStatus, "Creating project.");
    try {
      const project = await api("/projects", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ name, description, parentId: Number(selectedDestination(createParent).value) || null }),
      });
      projectForm.reset();
      projectDialog.close();
      selectView(String(project.id));
      if (await loadLibrary()) showMessage(libraryStatus, "Project created.", "success");
    } catch (error) {
      showMessage(projectStatus, requestError(error, "Could not confirm project creation. Try again."), "error");
    } finally {
      projectDialog.removeAttribute("data-busy");
      createProjectButton.disabled = false;
    }
  });

  const projectMoveForm = document.querySelector("#project-move-form");
  const projectMoveStatus = document.querySelector("#project-move-status");
  const submitMove = projectMoveForm.querySelector('[type="submit"]');
  projectMoveButton.addEventListener("click", () => {
    const project = projects.find(p => String(p.id) === view);
    if (!project) return;
    parentOptions(moveParent, project, project.parentId);
    document.querySelector("#project-move-path").textContent = project.path;
    showMessage(projectMoveStatus, "");
    submitMove.disabled = true;
    showDestinationForm(projectMoveDialog, moveParent);
  });
  moveParent.addEventListener("change", () => {
    const project = projects.find(p => String(p.id) === view);
    submitMove.disabled = !project || selectedDestination(moveParent).value === String(project.parentId ?? "");
  });
  projectMoveForm.addEventListener("submit", async event => {
    event.preventDefault();
    if (submitMove.disabled) return;
    const parentId = selectedDestination(moveParent).value;
    const path = "/projects/" + view + "/parent";
    submitMove.disabled = moveParent.disabled = true;
    projectMoveDialog.setAttribute("data-busy", "");
    try {
      await api(parentId ? path + "/" + parentId : path, { method: parentId ? "PUT" : "DELETE" });
      projectMoveDialog.close();
      revealedProject = undefined;
      if (await loadLibrary()) showMessage(libraryStatus, "Project moved.", "success");
    } catch (error) {
      showMessage(projectMoveStatus, requestError(error, "Could not move this branch. Refresh the library to check its destinations."), "error");
    } finally {
      submitMove.disabled = moveParent.disabled = false;
      projectMoveDialog.removeAttribute("data-busy");
    }
  });

  deleteProjectButton.addEventListener("click", async () => {
    const project = projects.find(item => String(item.id) === view);
    if (!project) return;
    const promotion = project.hasChildren ? " Its subprojects will move up one level with their documents." : "";
    if (!window.confirm("Delete " + project.path + "? Its directly filed documents will move to Unassigned." + promotion)) return;
    deleteProjectButton.disabled = true;
    try {
      await api("/projects/" + project.id, { method: "DELETE" });
      try { localStorage.removeItem(projectEmojiKey(project.id)); } catch { /* Browser storage is optional. */ }
      selectView(String(project.parentId ?? "all"));
      if (await loadLibrary()) showMessage(libraryStatus, "Project deleted.", "success");
    } catch (error) {
      showMessage(libraryStatus, requestError(error, "Could not confirm project deletion. Refresh before retrying."), "error");
    } finally {
      deleteProjectButton.disabled = false;
    }
  });

  document.querySelector("#search-form").addEventListener("submit", event => {
    event.preventDefault();
    showMessage(libraryStatus, "");
    term = search.value.trim();
    loadLibrary();
  });
  refresh.addEventListener("click", () => {
    showMessage(libraryStatus, "");
    loadLibrary();
  });
  loadLibrary().then(loaded => {
    if (loaded) showMessage(libraryStatus, "");
  });
}

function startDetail() {
  const refresh = document.querySelector("#refresh");
  const status = document.querySelector("#detail-status");
  const details = document.querySelector("#document-details");
  const openPdf = document.querySelector("#open-pdf");
  const heading = document.querySelector("#document-heading");
  const deleteButton = document.querySelector("#delete-document");
  const backLabel = document.querySelector("#back-label");
  const projectLink = document.querySelector("#detail-project");
  const params = new URLSearchParams(window.location.search);
  const id = params.get("id");
  const backView = params.get("project") || "all";
  const libraryUrl = viewUrl(backView);
  document.querySelector("#back-to-library").href = libraryUrl;
  if (backView !== "all") backLabel.textContent = backView === "unassigned" ? "Unassigned" : "Back to project";

  const summaryButton = document.querySelector("#regenerate-summary");
  const documentPath = "/documents/" + encodeURIComponent(id);
  const summaryFeedback = document.querySelector("#summary-feedback");
  const pollDetail = processingPoll(() => api(documentPath), paintDocumentSummary);

  function paintDocumentSummary(record) {
    const active = paintProcessing(document.querySelector("#detail-processing"), record.processingStatus ?? "METADATA");
    const summary = document.querySelector("#detail-summary");
    summary.textContent = record.summary || "No summary available.";
    summary.classList.toggle("muted", !record.summary);
    summaryButton.hidden = !record.hasPdf;
    summaryButton.disabled = !record.regeneratable;
    summaryButton.querySelector("span").textContent = record.processingStatus === "SUMMARY_FAILED" ? "Retry" :
      record.summary ? "Regenerate" : "Generate";
    const failed = record.processingStatus === "SUMMARY_FAILED";
    showMessage(summaryFeedback, failed ? (record.summary
      ? "Regeneration failed. Your previous summary is shown below."
      : "The summary could not be generated.") : "", failed ? "error" : "");
    return active;
  }

  summaryButton.addEventListener("click", async () => {
    if (summaryButton.disabled) return;
    pollDetail(false);
    summaryButton.disabled = refresh.disabled = deleteButton.disabled = true;
    showMessage(summaryFeedback, "Requesting summary…");
    try {
      const record = await api(documentPath + "/summary", { method: "POST" });
      pollDetail(paintDocumentSummary(record));
    } catch (error) {
      showMessage(summaryFeedback, requestError(error, error.status === 400
        ? "No saved OCR text is available for this PDF."
        : "Could not confirm the summary request. Refresh to check its status."), "error");
      summaryButton.disabled = false;
    } finally {
      refresh.disabled = deleteButton.disabled = false;
    }
  });

  async function loadDocument() {
    pollDetail(false);
    summaryButton.disabled = true;
    if (!id || !/^[1-9]\d*$/.test(id)) {
      showMessage(status, "No document selected. Go back to the library and choose a document.", "error");
      refresh.hidden = true;
      return;
    }
    refresh.disabled = true;
    deleteButton.disabled = true;
    details.setAttribute("aria-busy", "true");
    showMessage(status, details.hidden ? "Loading document…" : "");
    try {
      const record = await api(`/documents/${encodeURIComponent(id)}`);
      let projectName = "Unassigned";
      if (record.projectId != null) {
        projectName = `Project #${record.projectId}`;
        // Show the document even if the optional project-name lookup fails.
        try {
          const projects = await api("/projects");
          projectName = projectHierarchy(projects).find(project => project.id === record.projectId)?.path ?? projectName;
        } catch { /* Keep the saved project ID as a fallback. */ }
      }
      heading.textContent = record.title;
      document.title = `${record.title} · Paperless`;
      document.querySelector("#detail-id").textContent = record.id;
      projectLink.textContent = projectName;
      projectLink.href = viewUrl(record.projectId ?? "unassigned");
      if (String(record.projectId) === backView) backLabel.textContent = projectName;
      pollDetail(paintDocumentSummary(record));
      openPdf.href = "/api/documents/" + encodeURIComponent(id) + "/pdf";
      openPdf.hidden = !record.hasPdf;
      details.hidden = false;
      deleteButton.hidden = false;
      showMessage(status, "");
    } catch (error) {
      openPdf.hidden = true;
      details.hidden = true;
      deleteButton.hidden = true;
      heading.textContent = error.status === 404 ? "Document not found" : "Document";
      showMessage(status, error.status === 404
        ? "This document does not exist. Go back to your library to choose another document."
        : requestError(error, "Could not load this document. Please select Refresh to try again."), "error");
    } finally {
      details.removeAttribute("aria-busy");
      refresh.disabled = false;
      deleteButton.disabled = false;
    }
  }
  deleteButton.addEventListener("click", async () => {
    if (deleteButton.disabled) return;
    if (!window.confirm(`Delete document "${heading.textContent}"? This cannot be undone.`)) return;

    deleteButton.disabled = true;
    refresh.disabled = true;
    showMessage(status, "");
    try {
      await api(`/documents/${encodeURIComponent(id)}`, { method: "DELETE" });
      window.location.assign(libraryUrl);
    } catch (error) {
      showMessage(status, requestError(error, "Could not confirm document deletion. Refresh the document before trying again."), "error");
      deleteButton.disabled = false;
      refresh.disabled = false;
    }
  });
  refresh.addEventListener("click", loadDocument);
  loadDocument();
}

enterLibrary().catch(() => {
  const status = document.querySelector("#account-status");
  status.textContent = "Could not open your library. Reload to try again.";
  document.body.hidden = false;
});
