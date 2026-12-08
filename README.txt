Pocket Budget - Android project (latest)

WHAT'S NEW IN THIS VERSION
- Automatic message scanning:
  * Bank SMS are captured the moment they arrive, even when the app is closed (a small "Spent Rs..." notification appears).
  * A background check every 15 minutes (and after a restart) picks up anything the live receiver missed.
  * While the app is open it re-checks every 20 seconds, so you never need to tap Rescan.
  * Messages stay queued until the app has saved them, so nothing is lost if the app is closed suddenly.
  * Wider bank-message detection (sent / txn / transferred / debit card ...); OTPs and promotions are ignored.
  * The same message is never added twice (live capture vs inbox scan).
- Spend tab is much faster: it shows 40 transactions at a time ("Show more" loads the rest) and the category or bank editor opens only when you tap the pencil.
- Cloud account: API key, project ID and email are pre-filled. Just enter your password and tap Create account (first time) or Sign in.
  The app also saves to the cloud when you leave it.

BUILD
1. Create a GitHub repository and upload everything in this folder (keep the hidden .github folder and app/pocketbudget.jks).
2. Open the Actions tab and wait for "Build APK" to get a green check.
3. Open that run, scroll to Artifacts, download PocketBudget-apk and unzip it.
   Inside: release/app-release.apk (try this one first) and debug/app-debug.apk.

INSTALL
- Package name is com.pocketbudget.tracker. Same signing key as before, so this installs as an UPDATE and keeps your data.
- Open the .apk from Chrome > Downloads or your phone's File Manager. Allow "Install unknown apps" if asked.
- If Play Protect asks, choose "Install anyway". Needs Android 8 or newer.

AFTER INSTALLING (needed for automatic scanning)
- Allow SMS and notifications. On Android 13+: Settings > Apps > Pocket Budget > menu (three dots) > Allow restricted settings, then allow SMS again.
- Settings > Apps > Pocket Budget > Battery > Unrestricted (stops Xiaomi/Oppo/Vivo/Samsung from killing background checks).

FIREBASE (one time, in console.firebase.google.com, project pocket-budget-fdb6f)
1. Build > Authentication > Get started > Sign-in method > turn ON Email/Password.
2. Build > Firestore Database > Create database (production mode). (The app uses Firestore, not "Storage".)
3. Firestore > Rules tab, replace everything with the text below and Publish:

rules_version = '2';
service cloud.firestore {
  match /databases/{database}/documents {
    match /users/{userId}/{document=**} {
      allow read, write: if request.auth != null && request.auth.uid == userId;
    }
  }
}

4. In the app: Profile > Cloud account > enter a password > Create account. On other phones use Sign in with the same password.
