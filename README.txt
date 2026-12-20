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
- Automatic backup: a full backup file (.json) is saved every 12 hours (twice a day) even when the app is closed. The last 14 copies are kept on the phone
  and each one is also written to the backup file you chose in Profile > Backup and sync (e.g. Google Drive), unless that file already holds newer data from another phone.
  Profile > Backup and sync > Automatic backup shows the last run, a "Back up now" button and a list of copies you can restore.
- Money received under a category now comes off that category: pay 340 for Food and receive 120 marked Food, and Food shows 220.
  Tap the pencil on a received item and pick the category. Received money left in "Other" (like salary) is not taken off anything.
  This applies to budgets, alerts, Home, Spend totals, graphs, monthly reports and the Excel summary.
- PhonePe / Google Pay / Paytm / BHIM / CRED payments that send no bank SMS: the app reads their "Payment successful" notifications.
  Turn it on once: Profile > Backup and sync > Phone payments > Turn on notification access (Settings > Notification access > Pocket Budget).
  Failed or pending payments are ignored until they succeed. If the bank SMS also arrives, it is matched to the same payment (and fills in the bank), not counted twice.
  Another way: in PhonePe open the payment, take a screenshot and Share it to Pocket Budget; the app reads the screenshot.
- Dates: a pasted message now keeps the date written in it (11Dec26, 11-12-2026, 11 Dec 2026 ...) instead of today's date. Messages read from the inbox use the date they were received.
- Reading old messages: after this update the app reads your whole inbox once (including older bank messages that were missed before). Profile > Rescan does it again any time,
  and tells you if any bank message could not be understood. A message that could not be read is no longer remembered as "done", so a rescan retries it.
- If your bank messages are not read at all: a red-bordered "Automatic reading is OFF" box now appears on Home and Spend when SMS permission is missing,
  with the exact steps (App info > three dots > Allow restricted settings > Permissions > SMS > Allow). Profile > Backup and sync > "Reading your messages" shows
  how many messages the app can see and how many look like bank messages.
- Better reading: long merchant names (PRIVATE LIMITED ...), double spaces, Standard Chartered style messages, "Balances are ..." replies. IPO block/unblock notices are ignored.
- One bad message can no longer stop the others from being read (before, a single unreadable message could silently block the whole inbox scan).
- Profile > Backup and sync > "Reading your messages": "Show my latest bank messages" lists what the app sees in your inbox, marks each one In app / Not added yet / Could not read,
  and has an Add button per message and "Add all missing". "Last scan" shows how many were read, added, skipped, and the first error if any.
- The full inbox is read once more after this update.
- Backup route for bank messages: with Notification access ON (same switch as PhonePe/GPay), bank messages shown by your Messages app are also captured from the notification.
  This works even if the phone blocks the normal SMS route or the bank sends RCS chats. The same message is never added twice.
- vivo / iQOO / Oppo / Realme / Xiaomi / Samsung: set Battery to Unrestricted and allow Autostart for Pocket Budget, or the phone may not wake the app for new messages.
  (Every time you open the app it also reads the inbox since the last time, so nothing is lost.)
- Chits: mark a payment with the category Chits and the matching installment in Chits and insurance is ticked as paid (same amount, nearest month; if several chits match,
  the one whose name appears in the payment wins, and the message tells you which). Change the category again, or delete the payment, and the tick is removed.
  New payments from a merchant you already put in Chits are ticked automatically.
- Give and Borrow: two new categories in the category list. Mark a payment Give or Borrow and a window asks who it is for, listing the people already in Lent and borrowed
  (the one that looks like the payee first) or a new name. The amount is added to that person: debit + Give = You gave, credit + Give = Paid you back,
  credit + Borrow = You borrowed, debit + Borrow = You paid back. These are not counted as spending or as received money. Change the category or delete the payment and the entry is removed.
- Cloud account: API key, project ID and email are pre-filled. Just enter your password and tap Create account (first time) or Sign in.
  The app also saves to the cloud when you leave it.

BUILD (one APK only)
1. Create a GitHub repository and upload everything in this folder (keep the hidden .github folder and app/pocketbudget.jks).
2. Open the Actions tab and wait for "Build APK" to get a green check (a few minutes).
3. Download the APK:  repository > Releases (right side) > "Pocket Budget (latest)" > PocketBudget.apk   (a direct download, no unzipping).
   Backup place: the run page > Artifacts > PocketBudget (a zip holding the same single PocketBudget.apk).
   If Releases is empty: Settings > Actions > General > Workflow permissions > "Read and write permissions" > Save, then run the build again.
   There is only ONE APK: it is the full app, release-signed. There is no separate debug APK any more.

INSTALL
- Package name is com.pocketbudget.tracker. Same signing key as before, so this installs as an UPDATE and keeps your data.
- Open PocketBudget.apk from Chrome > Downloads or your phone's File Manager. Allow "Install unknown apps" if asked.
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
