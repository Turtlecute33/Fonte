// The "add to Fonte" page. With a link after "#": opens Fonte with it. With no link: makes the link and the badge
// for a developer. No request leaves this page. Text from the address goes into the page only as text, and the one
// address that the page opens always starts with "fonte://add/".
"use strict";

// The same value as AddLink.PAGE in the app: the app also reads a link to this page when the user pastes or shares it.
const PAGE = "https://fonte.turtlecute.org/add/";
const BADGES = "https://fonte.turtlecute.org/badge/";
const SAMPLE = "https://github.com/owner/repo";
// The app reads no more than this (AddLink.MAX_TEXT).
const MAX = 16384;

const $ = (id) => document.getElementById(id);

/** Percent-decoding only: "+" stays, as in the app. Null for a bad sequence. */
function decode(text) {
  try {
    return decodeURIComponent(text);
  } catch {
    return null;
  }
}

/** As encodeURIComponent, and also the characters that end a Markdown link or an HTML attribute. */
const encode = (text) => encodeURIComponent(text).replace(/[!'()*]/g, (c) => "%" + c.charCodeAt(0).toString(16).toUpperCase());

/**
 * What the app reads from the part after "fonte://add/" (AddLink.add): the link, as it is or percent-encoded, then
 * the options in its query. Other parameters stay with the link. Null when there is no link.
 */
function read(rest) {
  const cut = rest.indexOf("#");
  const fragment = cut < 0 ? "" : rest.slice(cut + 1);
  const head = cut < 0 ? rest : rest.slice(0, cut);
  const mark = head.indexOf("?");
  const path = mark < 0 ? head : head.slice(0, mark);
  let prerelease = false;
  let filter = "";
  const kept = [];
  for (const param of (mark < 0 ? "" : head.slice(mark + 1)).split("&")) {
    if (!param) continue;
    const eq = param.indexOf("=");
    const key = (eq < 0 ? param : param.slice(0, eq)).toLowerCase();
    const value = eq < 0 ? "" : param.slice(eq + 1);
    if (key === "prerelease") prerelease = value === "1" || value.toLowerCase() === "true";
    else if (key === "filter") filter = (decode(value) ?? "").trim();
    else kept.push(param);
  }
  const base = path.includes("://") ? path : decode(path);
  if (!base || !base.trim()) return null;
  const link = base + (kept.length ? "?" + kept.join("&") : "") + (fragment ? "#" + fragment : "");
  // As in the app: a character that does not show can make a link look like another one.
  if (HIDDEN.test(link) || HIDDEN.test(filter)) return null;
  return { link, prerelease, filter };
}

/** Controls, direction marks, characters of no width, and each space that is not the usual one. */
const HIDDEN = /[\p{C}\p{Zl}\p{Zp}]|(?! )\p{Zs}/u;

/** The part after "fonte://add/" or after "#": the link as it is when that is safe, or encoded with the options. */
function write(link, prerelease, filter) {
  const options = [];
  if (prerelease) options.push("prerelease=1");
  if (filter) options.push("filter=" + encode(filter));
  if (!options.length && !/[\s"'<>()\\^`{|}]/.test(link)) return link;
  return encode(link) + (options.length ? "?" + options.join("&") : "");
}

// ---------------------------------------------------------------- the page that a button opens

function showOpen(rest) {
  const request = rest.length <= MAX ? read(rest) : null;
  const deep = "fonte://add/" + rest;
  const android = /Android/i.test(navigator.userAgent);
  $("open-options").replaceChildren();
  for (const id of ["open-stuck", "open-desktop", "open-copy"]) $(id).hidden = true;
  $("open-button").hidden = !request || !android;
  $("open-check").hidden = !request;
  $("open-label").hidden = !request;
  if (!request) {
    $("open-title").textContent = "This link is not correct";
    $("open-link").textContent = "The address has no app link after the #, or the link has characters that do not show.";
    return;
  }
  $("open-title").textContent = "Add this app to Fonte";
  $("open-link").textContent = request.link.replace(/^https:\/\//i, "");
  const chips = [];
  if (request.prerelease) chips.push("With pre-releases");
  if (request.filter) chips.push("APK filter: " + request.filter);
  for (const text of chips) $("open-options").appendChild(Object.assign(document.createElement("li"), { textContent: text }));
  $("open-button").setAttribute("href", deep);
  if (!android) {
    $("open-desktop").hidden = false;
    $("open-copy").hidden = false;
    $("open-copy").onclick = () => copy(location.href, $("open-copy"));
    return;
  }
  // The browser opens Fonte at once when it permits that after a tap on a link. If not, the button is there.
  // Not in a frame of another page: there the visitor must see this page and tap the button.
  if (top !== self) return;
  let left = false;
  const leave = () => (left = true);
  addEventListener("blur", leave, { once: true });
  document.addEventListener("visibilitychange", () => document.hidden && leave(), { once: true });
  location.href = deep;
  setTimeout(() => ($("open-stuck").hidden = left), 1800);
}

// ---------------------------------------------------------------- the guide for developers

const LINK = /^(?:(?:https?|fdroidrepos):\/\/)?[a-z0-9.-]+\.[a-z]{2,}\/\S+$/i;

function showMake() {
  const typed = $("link").value.trim();
  const filter = $("filter").value.trim();
  const prerelease = $("prerelease").checked;
  const badge = document.querySelector("input[name=badge]:checked").value;

  const badLink = typed !== "" && !LINK.test(typed);
  let badFilter = false;
  try {
    new RegExp(filter.replace(/^!/, ""));
  } catch {
    badFilter = true;
  }
  mark("link", badLink, "This is not a link to an app. Example: " + SAMPLE);
  mark("filter", badFilter, "This is not a regular expression.");

  const rest = write(badLink || !typed ? SAMPLE : typed, prerelease, badFilter ? "" : filter);
  const web = PAGE + "#" + rest;
  const image = BADGES + badge + ".svg";
  $("out-html").textContent = `<a href="${web.replace(/&/g, "&amp;")}"><img src="${image}" alt="Get it on Fonte" height="80"></a>`;
  $("out-md").textContent = `[![Get it on Fonte](${image})](${web})`;
  $("out-web").textContent = web;
  $("out-app").textContent = "fonte://add/" + rest;
  $("preview").setAttribute("href", "#" + rest);
  $("preview-badge").setAttribute("src", "../badge/" + badge + ".svg");
}

/** Shows [text] below a field with a problem, in the place of the help text of the field. */
function mark(id, bad, text) {
  $(id).setAttribute("aria-invalid", String(bad));
  $(id + "-help").hidden = bad;
  $(id + "-error").hidden = !bad;
  $(id + "-error").textContent = bad ? text : "";
}

async function copy(text, button) {
  try {
    await navigator.clipboard.writeText(text);
  } catch {
    // No clipboard access (an old browser, or a page that is not on https): select the text, for a manual copy.
    const target = button.dataset.copy && $(button.dataset.copy);
    if (!target) return;
    getSelection().selectAllChildren(target);
    return;
  }
  const label = button.textContent;
  button.textContent = "Copied";
  button.classList.add("done");
  setTimeout(() => {
    button.textContent = label;
    button.classList.remove("done");
  }, 1400);
}

// ---------------------------------------------------------------- start

function show() {
  const rest = location.hash.slice(1);
  // "#format" is a place in the guide, and no app link.
  const open = rest !== "" && !document.getElementById(rest);
  if ($("open").hidden === open) scrollTo(0, 0);
  $("open").hidden = !open;
  $("make").hidden = open;
  document.title = open ? "Add to Fonte" : "Add to Fonte: a button for your app";
  if (open) showOpen(rest);
  else showMake();
}

$("form").addEventListener("input", showMake);
$("form").addEventListener("submit", (event) => event.preventDefault());
for (const button of document.querySelectorAll(".copy")) button.addEventListener("click", () => copy($(button.dataset.copy).textContent, button));
addEventListener("hashchange", show);
show();
