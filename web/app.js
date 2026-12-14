// The link is <page>/#<id>.<key>.<database host>. Browsers never send the part after # to a
// server, so the key stays with whoever has the link; the position is decrypted here.
const $ = id => document.getElementById(id);
// Titles are light, their last word bold, as in the app.
const show = (title, sub = "", late = false) => {
  if ($("title").textContent !== title) {
    const cut = title.lastIndexOf(" ") + 1, b = document.createElement("b");
    b.textContent = title.slice(cut);
    $("title").replaceChildren(title.slice(0, cut), b);
  }
  $("sub").textContent = sub;
  $("sub").classList.toggle("late", late);
};

const bytes = s => Uint8Array.from(atob(s.replace(/-/g, "+").replace(/_/g, "/")), c => c.charCodeAt(0));

function parseLink(hash) {
  const m = /^#([\w-]{22})\.([\w-]{22})\.([a-z0-9.-]+(?::\d+)?)$/.exec(hash);
  if (!m) return null;
  const local = location.hostname === "localhost" && m[3].startsWith("localhost:"); // testing on this computer
  if (!local && !/^[a-z0-9-]+(\.[a-z0-9-]+)?\.(firebaseio\.com|firebasedatabase\.app)$/.test(m[3])) return null;
  return { id: m[1], key: m[2], db: (local ? "http://" : "https://") + m[3] };
}

async function open(key, sealed) {
  const b = bytes(sealed);
  const plain = await crypto.subtle.decrypt({ name: "AES-GCM", iv: b.subarray(0, 12) }, key, b.subarray(12));
  const p = JSON.parse(new TextDecoder().decode(plain));
  if (![p.lat, p.lon, p.t].every(Number.isFinite)) throw new Error("bad position");
  return p;
}

const ago = ms => {
  const s = Math.max(0, Math.round(ms / 1000));
  if (s < 60) return `${s} s ago`;
  const m = Math.round(s / 60);
  return m < 60 ? `${m} min ago` : `${Math.floor(m / 60)} h ${m % 60} min ago`;
};

let map, marker, last = null, state = "waiting", connected = true, follow = true;

/** The app's own dark Google map (GoogleRouteMap.kt), so the rider and the watchers see the same one. */
const NIGHT = [
{"elementType":"geometry","stylers":[{"color":"#16171a"}]},
{"elementType":"labels.text.fill","stylers":[{"color":"#c9cbd1"}]},
{"elementType":"labels.text.stroke","stylers":[{"color":"#16171a"}]},
{"featureType":"poi","elementType":"geometry","stylers":[{"color":"#1f2125"}]},
{"featureType":"poi.park","elementType":"geometry","stylers":[{"color":"#1a2a1f"}]},
{"featureType":"road","elementType":"geometry.fill","stylers":[{"color":"#5d6068"}]},
{"featureType":"road","elementType":"geometry.stroke","stylers":[{"color":"#0e0f11"}]},
{"featureType":"road.arterial","elementType":"geometry.fill","stylers":[{"color":"#8a8d96"}]},
{"featureType":"road.highway","elementType":"geometry.fill","stylers":[{"color":"#c7a15a"}]},
{"featureType":"road.local","elementType":"geometry.fill","stylers":[{"color":"#4c4f56"}]},
{"featureType":"water","elementType":"geometry","stylers":[{"color":"#0b2236"}]},
{"featureType":"transit","stylers":[{"visibility":"off"}]}
];

// Google's loader, asked for only once there is a position to show. config.js holds the key (see README).
const google_ = () => google_.once ??= new Promise((ok, fail) => {
  if (!window.MAPS_KEY) return fail(new Error("no map key"));
  window.mapsReady = ok;
  window.gm_authFailure = () => { $("map").textContent = "The map couldn't load"; }; // key refused
  const s = document.createElement("script");
  s.src = `https://maps.googleapis.com/maps/api/js?key=${encodeURIComponent(window.MAPS_KEY)}&v=quarterly&loading=async&callback=mapsReady`;
  s.onerror = () => fail(new Error("map blocked"));
  document.head.append(s);
});

const dot = late => ({ path: google.maps.SymbolPath.CIRCLE, scale: 10, fillOpacity: 1,
  fillColor: late ? "#7f877c" : "#d14a1f", strokeColor: "#ffffff", strokeWeight: 5 });

/** Where to centre the map so the rider sits in the part the card doesn't cover. */
function centred(p) {
  const box = $("panel").getBoundingClientRect();
  if (box.width < innerWidth * .7) return { lat: p.lat, lng: p.lon }; // wide screens: the card is off to a side
  const lat = p.lat - (innerHeight - box.top) / 2 * 360 / (256 * 2 ** (map?.getZoom() ?? 15)) * Math.cos(p.lat * Math.PI / 180);
  return { lat, lng: p.lon };
}

async function place(p) {
  const at = { lat: p.lat, lng: p.lon };
  if (!map) {
    // Without the map the panel and the Maps link still work.
    try { await google_(); } catch { $("map").textContent = "The map couldn't load"; return; }
    if (map || !last) return; // a second position was faster, or the share ended meanwhile
    const now = { lat: last.lat, lng: last.lon };
    map = new google.maps.Map($("map"), { center: centred(last), zoom: 15, styles: NIGHT, backgroundColor: "#16171a",
      disableDefaultUI: true, zoomControl: true, zoomControlOptions: { position: google.maps.ControlPosition.TOP_RIGHT }, clickableIcons: false, gestureHandling: "greedy" });
    new google.maps.TrafficLayer({ map });
    marker = new google.maps.Marker({ map, position: now, icon: dot(false), title: "Rider" });
    // Looking around stops the following until asked for again.
    map.addListener("dragstart", () => { follow = false; $("centre").hidden = false; });
    map.addListener("zoom_changed", () => { if (follow && last) map.setCenter(centred(last)); });
    return draw();
  }
  marker.setPosition(at);
  if (follow) map.panTo(centred(p));
}

function draw() {
  if (state === "ended") {
    $("facts").hidden = $("maps").hidden = $("centre").hidden = true;
    $("map").hidden = true;
    return show("This share has ended", "Ask for a new link to follow the next ride.");
  }
  if (!last) return show("Waiting for the first position", connected ? "It appears here by itself." : "No connection. Trying again.", !connected);
  const age = Date.now() - last.t, late = age > 90_000;
  const name = String(last.name || "The rider").slice(0, 32);
  show(late ? `${name} is out of signal` : last.kmh > 3 ? `${name} is riding` : `${name} has stopped`,
    connected ? `${late ? "Last seen" : "Updated"} ${ago(age)}` : `You're offline. Last seen ${ago(age)}`, late || !connected);
  $("facts").hidden = late;
  $("speed").textContent = Math.max(0, Math.round(Number(last.kmh) || 0));
  $("etaBox").hidden = !last.eta;
  $("eta").textContent = String(last.eta || "").slice(0, 8);
  $("maps").hidden = false;
  $("maps").href = `https://www.google.com/maps/search/?api=1&query=${last.lat},${last.lon}`;
  if (marker && marker.late !== late) { marker.late = late; marker.setIcon(dot(late)); }
}

async function start() {
  const link = parseLink(location.hash);
  if (!link) { $("map").hidden = true; return show("This link isn't complete", "Open the whole link you were sent, or ask for it again."); }
  let key;
  try { key = await crypto.subtle.importKey("raw", bytes(link.key), "AES-GCM", false, ["decrypt"]); }
  catch { $("map").hidden = true; return show("This link can't be opened", "Ask for it to be sent again."); }

  function listen() {
    const es = new EventSource(`${link.db}/live/${link.id}/d.json`);
    es.onopen = () => { connected = true; draw(); };
    es.onerror = () => {
      connected = false; draw();
      // The browser retries by itself, unless the server refused outright.
      if (es.readyState === EventSource.CLOSED) setTimeout(listen, 10_000);
    };
    es.addEventListener("put", async e => {
      connected = true;
      const { data } = JSON.parse(e.data);
      if (data === "") { state = "ended"; es.close(); last = null; return draw(); }
      if (typeof data !== "string") return draw(); // nothing sent yet
      try {
        const p = await open(key, data);
        if (last && p.t < last.t) return;
        last = p; draw(); place(p);
      } catch { if (!last) show("This link can't be opened", "Part of it may be missing. Ask for it again.", true); }
    });
  }
  draw();
  listen();
  setInterval(() => { if (last) draw(); }, 1000);
}

$("centre").onclick = () => { follow = true; $("centre").hidden = true; if (last) place(last); };
// A new link opened in the same tab only changes the part after #.
addEventListener("hashchange", () => location.reload());
start();
