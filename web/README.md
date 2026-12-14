# Live ride page

What people see when a rider shares their live location from Helianthus. Static files; the build only copies
them and writes the map key into `config.js`.

The phone encrypts each position (AES-GCM) and writes it to a Firebase Realtime Database. This page reads
it and decrypts it in the browser. The key is in the link after the `#`, which is never sent to a server,
so neither Firebase nor Vercel can read a position. The map is Google's, so Google sees which area is viewed. `d` holds the encrypted position; `w` is a secret only
the phone knows, so someone with the link can watch but not write.

## Setup, once

**Firebase**

1. At console.firebase.google.com, create a project (no Analytics needed) and stay on the free Spark plan.
2. Build > Realtime Database > Create database. Pick the Singapore region and locked mode.
3. In the Rules tab, replace everything with `database.rules.json` from this folder, then Publish.
4. Copy the database address from the Data tab. It looks like `https://name-default-rtdb.asia-southeast1.firebasedatabase.app`.

**Google Maps key**

The page uses the same key as the app, `GOOGLE_PLACES_KEY`. In console.cloud.google.com:

1. Enable "Maps JavaScript API" in the key's project.
2. If the key has API restrictions, add Maps JavaScript API to them.
3. Application restrictions must not be "Android apps": Google refuses such a key on a web page, and a key
   can't be limited to an Android app and a website at once. Without that limit anyone who copies the key from
   the page can use it, so keep the API restrictions on and set daily quotas and a budget alert. A second
   key limited to the page's address, put in Vercel under the same name, avoids this.

**Vercel**

1. At vercel.com/new, under "Import Git Repository", pick this repository itself. (Pasting its address clones it into a
   new repository, which then never gets updates.)
2. Root Directory may be `web` or empty; both have a `vercel.json` (keep the two in step). Add the environment variable `GOOGLE_PLACES_KEY` with the key above, and deploy.
3. Copy the page's address, for example `https://helianthus.vercel.app`.

**GitHub**

In the repository's Settings > Secrets and variables > Actions, add `FIREBASE_DB_URL` and `SHARE_PAGE_URL`
with the two addresses, then run the Android APK workflow. For local builds, put the same two names in
`local.properties`.
