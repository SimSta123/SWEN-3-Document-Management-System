// Use the session cookie for authentication and a separate CSRF token for writes.
async function accountRequest(path, options = {}) {
  const headers = new Headers(options.headers);
  if (options.method && options.method !== "GET") {
    const csrf = await fetch("/api/auth/csrf", { cache: "no-store", signal: AbortSignal.timeout(10000) });
    if (!csrf.ok) throw new Error("Could not verify session");
    headers.set("X-CSRF-TOKEN", (await csrf.json()).token);
  }
  return fetch("/api" + path, { ...options, headers, cache: "no-store", signal: AbortSignal.timeout(10000) });
}

function goToLogin() {
  const next = location.pathname + location.search;
  location.replace("/login.html?next=" + encodeURIComponent(next));
}

function returnToLibrary() {
  const next = new URLSearchParams(location.search).get("next") || "/";
  let target;
  try {
    target = new URL(next, location.origin);
  } catch {
    location.replace("/");
    return;
  }
  location.replace(target.origin === location.origin && ["/", "/index.html", "/document.html"].includes(target.pathname)
    ? target.pathname + target.search : "/");
}

async function enterLibrary() {
  const session = await accountRequest("/auth/me");
  if (session.status === 401) {
    goToLogin();
    return;
  }
  if (!session.ok) throw new Error("Could not open session");
  const account = await session.json();
  const logout = document.querySelector("#logout");
  logout.title = "Sign out of " + account.username;
  logout.addEventListener("click", async () => {
    logout.disabled = true;
    try {
      const result = await accountRequest("/auth/logout", { method: "POST" });
      if (!result.ok && result.status !== 401) throw new Error();
      location.replace("/login.html");
    } catch {
      document.querySelector("#account-status").textContent = "Could not sign out. Try again.";
      logout.disabled = false;
    }
  });
  document.body.hidden = false;
  if (document.body.dataset.page === "dashboard") startDashboard();
  else startDetail();
}

function startLogin() {
  const form = document.querySelector("#account-form");
  const password = form.elements.password;
  const heading = document.querySelector("h1");
  const submit = document.querySelector("#submit-account");
  const toggle = document.querySelector("#toggle-registration");
  const help = document.querySelector("#registration-help");
  const status = document.querySelector("#account-status");
  let register = false;
  function setMode(value) {
    register = value;
    heading.textContent = submit.textContent = register ? "Create account" : "Sign in";
    toggle.textContent = register ? "Sign in with an existing account" : "Create an account";
    help.hidden = !register;
    password.autocomplete = register ? "new-password" : "current-password";
    password.minLength = register ? 8 : 1;
    if (register) {
      password.pattern = "(?=.*\\p{Ll})(?=.*\\p{Lu})(?=.*\\p{Nd}).*";
      password.title = "Include a lowercase letter, an uppercase letter and a digit.";
    } else {
      password.removeAttribute("pattern");
      password.removeAttribute("title");
    }
    status.textContent = "";
  }
  toggle.addEventListener("click", () => { setMode(!register); form.elements.username.focus(); });
  form.addEventListener("submit", async event => {
    event.preventDefault();
    submit.disabled = toggle.disabled = true;
    status.textContent = "";
    const username = form.elements.username.value.trim();
    const credentials = { username, password: password.value };
    try {
      if (register) {
        const created = await accountRequest("/auth/register", {
          method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(credentials)
        });
        if (!created.ok) {
          status.textContent = created.status === 409 ? "That username is already in use."
            : created.status === 400 ? "Check the username and password requirements." : "Could not create the account. Try again.";
          return;
        }
        setMode(false);
      }
      const result = await accountRequest("/auth/login", { method: "POST", body: new URLSearchParams(credentials) });
      if (result.ok) returnToLibrary();
      else status.textContent = result.status === 401 ? "Incorrect username or password." : "Could not sign in. Try again.";
    } catch {
      status.textContent = "Could not reach Paperless. Check your connection and try again.";
    } finally {
      submit.disabled = toggle.disabled = false;
    }
  });
}

if (document.body.dataset.page === "login") startLogin();
window.addEventListener("pageshow", event => {
  if (event.persisted) location.reload();
});
