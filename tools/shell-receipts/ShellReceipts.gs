/**
 * Zoomies Shell receipts — Google Apps Script (V8).
 *
 * Purpose: find the Shell EasyPay receipt emails in this Gmail account and return only the fuel
 * lines as JSON at a secret link. All parsing (litres, price, grade, time, station) happens in
 * the Zoomies app, where it is unit-tested; this script is deliberately thin.
 *
 * It never returns card numbers, authorization codes or reference numbers: the response is cut
 * from the first "WELCOME ..." of a receipt to the "TOTAL FUEL" amount, and a receipt whose fuel
 * slice is missing or implausibly long is returned with "text": null instead.
 *
 * Setup (see README.md next to this file):
 *   1. Run setupZoomies(), review the permissions, allow it.
 *   2. Deploy > New deployment > Web app > Execute as Me, Who has access: Anyone.
 *   3. Run showZoomiesLink() and paste the logged link into Zoomies settings.
 *
 * The secret lives in Script Properties as ZOOMIES_SECRET.
 */

var SECRET_PROPERTY_ = 'ZOOMIES_SECRET';
var RECEIPT_QUERY_ = 'from:do-not-reply@shell.com subject:"receipt from Shell"';
var MAX_THREADS_ = 200;
var MAX_SLICE_CHARS_ = 400;

/**
 * Web app entry point.
 *
 * GET <web app url>?key=SECRET[&since=<epoch ms>]
 *
 * @param {Object} e Apps Script event (query parameters in e.parameter).
 * @return {ContentService.TextOutput} JSON.
 */
function doGet(e) {
  var params = (e && e.parameter) || {};
  var secret = PropertiesService.getScriptProperties().getProperty(SECRET_PROPERTY_);
  if (!secret || params.key !== secret) {
    return json_({ok: false, error: 'unauthorized'});
  }

  var since = 0;
  if (params.since) {
    var parsed = Number(params.since);
    if (isFinite(parsed) && parsed > 0) since = parsed;
  }

  var query = RECEIPT_QUERY_;
  if (since > 0) {
    // One day of overlap: Gmail's "after:" is date-granular and the pump may print a different
    // date than the email arrived. The app dedupes the overlap by message id.
    query += ' after:' + Utilities.formatDate(new Date(since - 86400000), 'UTC', 'yyyy/MM/dd');
  }

  var threads = GmailApp.search(query, 0, MAX_THREADS_);
  var receipts = [];
  threads.forEach(function(thread) {
    thread.getMessages().forEach(function(message) {
      var from = message.getFrom() || '';
      if (from.indexOf('do-not-reply@shell.com') === -1) return;
      var emailMs = message.getDate().getTime();
      if (emailMs <= since) return;
      var body = message.getPlainBody() || '';
      receipts.push({
        id: message.getId(),
        emailMs: emailMs,
        text: extractReceipt_(body),
        times: findTimes_(collapse_(body))
      });
    });
  });
  receipts.sort(function(a, b) { return a.emailMs - b.emailMs; });

  return json_({
    ok: true,
    version: 1,
    generatedAtMs: Date.now(),
    truncated: threads.length >= MAX_THREADS_,
    receipts: receipts
  });
}

// ---------------------------------------------------------------------------------------------
// Helpers the owner runs from the Apps Script editor (they show up in the Run menu).
// ---------------------------------------------------------------------------------------------

/** Creates the secret on first run; logs the next setup steps. */
function setupZoomies() {
  var props = PropertiesService.getScriptProperties();
  if (!props.getProperty(SECRET_PROPERTY_)) {
    props.setProperty(SECRET_PROPERTY_, Utilities.getUuid());
    Logger.log('Zoomies secret created.');
  } else {
    Logger.log('Zoomies secret already exists; keeping it.');
  }
  Logger.log('Next: deploy this script as a web app (Deploy > New deployment > Web app,');
  Logger.log('Execute as: Me, Who has access: Anyone), then run showZoomiesLink.');
}

/** Logs the private link to paste into Zoomies, or a hint when the script is not deployed yet. */
function showZoomiesLink() {
  var secret = PropertiesService.getScriptProperties().getProperty(SECRET_PROPERTY_);
  if (!secret) {
    Logger.log('No secret yet. Run setupZoomies first.');
    return;
  }
  var url = ScriptApp.getService().getUrl();
  if (!url) {
    Logger.log('This script has no web app URL yet. Deploy it first:');
    Logger.log('Deploy > New deployment > gear > Web app > Execute as: Me, access: Anyone.');
    return;
  }
  Logger.log(url + '?key=' + secret);
}

/** Replaces the secret; the previous link stops working immediately. */
function resetZoomiesKey() {
  PropertiesService.getScriptProperties().setProperty(SECRET_PROPERTY_, Utilities.getUuid());
  Logger.log('New secret created; the old link no longer works.');
  Logger.log('Run showZoomiesLink to get the new link.');
}

/** Logs the 3 newest extractions so the owner can check the slice before deploying. */
function testZoomiesExtract() {
  var threads = GmailApp.search(RECEIPT_QUERY_, 0, 20);
  var messages = [];
  threads.forEach(function(thread) {
    thread.getMessages().forEach(function(message) {
      var from = message.getFrom() || '';
      if (from.indexOf('do-not-reply@shell.com') !== -1) messages.push(message);
    });
  });
  messages.sort(function(a, b) { return b.getDate().getTime() - a.getDate().getTime(); });
  if (messages.length === 0) {
    Logger.log('No Shell receipts found for: ' + RECEIPT_QUERY_);
    return;
  }
  messages.slice(0, 3).forEach(function(message, index) {
    var collapsed = collapse_(message.getPlainBody() || '');
    Logger.log('--- receipt ' + (index + 1) + ' (id ' + message.getId() + ') ---');
    Logger.log('emailMs: ' + message.getDate().getTime());
    Logger.log('text: ' + extractReceipt_(collapsed));
    Logger.log('times: ' + JSON.stringify(findTimes_(collapsed)));
  });
}

// ---------------------------------------------------------------------------------------------
// Private helpers (trailing underscore; not shown as runnable entry points by convention).
// ---------------------------------------------------------------------------------------------

/** Collapses pipes and every whitespace run to single spaces, then trims. */
function collapse_(body) {
  return String(body).replace(/\|/g, ' ').replace(/\s+/g, ' ').trim();
}

/**
 * The fuel slice of a receipt: from "WELCOME" to the "TOTAL FUEL" amount, or null when it is
 * missing or longer than the limit (a sign the cut would carry personal data).
 */
function extractReceipt_(body) {
  var collapsed = collapse_(body);
  var match = collapsed.match(/WELCOME\b[\s\S]*?TOTAL FUEL\s*\$?\s*\d[\d.,]*/i);
  if (!match) return null;
  var slice = match[0];
  return slice.length > MAX_SLICE_CHARS_ ? null : slice;
}

/** All date-time strings printed in the body, in document order. */
function findTimes_(collapsed) {
  var re = /\b\d{1,2}\/\d{1,2}\/\d{4}\s+\d{1,2}:\d{2}(?::\d{2})?(?:\s*[AP]M)?/gi;
  return collapsed.match(re) || [];
}

/** JSON response in the shape Zoomies expects. */
function json_(value) {
  return ContentService.createTextOutput(JSON.stringify(value))
    .setMimeType(ContentService.MimeType.JSON);
}
