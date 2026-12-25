# Shell receipts for Zoomies

Zoomies can read the fuel lines of your Shell EasyPay receipt emails and log your fill-ups
automatically. A small script in your own Google account does the reading; the phone app only
ever gets the fuel line of each receipt.

## Set up the script

1. In a browser signed in to the Gmail account that receives your Shell receipts, open
   [script.google.com](https://script.google.com) → **New project**. Name it
   "Zoomies Shell receipts", replace the contents of `Code.gs` with `ShellReceipts.gs` from this
   folder, and click **Save**.
2. Click **Run** (with `setupZoomies` selected) → **Review permissions** → choose that account.
   If Google says "Google hasn't verified this app", click **Advanced** →
   **Go to Zoomies Shell receipts (unsafe)**. This is your own script; it is safe to allow. It
   reads Gmail, but it only ever returns the fuel lines of Shell receipts.
3. Optional: run `testZoomiesExtract` (select it in the Run menu) and check the log shows lines
   with litres and price.
4. **Deploy** → **New deployment** → click the gear → **Web app**. Set
   **Execute as: Me** and **Who has access: Anyone**, then click **Deploy**.
5. Run `showZoomiesLink` (select it in the Run menu) and copy the link that appears in the log
   (it ends in `?key=…`). Get it to the phone — emailing it to yourself works — then paste it into
   Zoomies → **Settings** → **Shell receipts** → **Save**.

## Notes

- Anyone with the link can read the fuel lines of your Shell receipts: station, grade, litres,
  price and time. Nothing else is ever included — no card numbers, authorization codes or
  references.
- If the link leaks, run `resetZoomiesKey` and then `showZoomiesLink` to get a new one.
- After editing the script you must redeploy it: **Deploy** → **Manage deployments** → edit →
  **Version: New version**. Otherwise the link keeps serving the old version.
- The first sync pulls in all past receipts. Receipts that Zoomies cannot confirm against the
  fuel gauge appear in a review list on the Trips screen.
