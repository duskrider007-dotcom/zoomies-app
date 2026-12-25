'use strict';

/**
 * Tests for tools/shell-receipts/ShellReceipts.gs.
 *
 * The script is loaded straight into a vm context with the Apps Script globals stubbed, so the
 * test exercises the real file (no copy of the logic). All fixture data is fictional.
 */

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const SCRIPT_PATH = path.join(__dirname, '..', 'ShellReceipts.gs');

// Sanitized receipt body in the pipe/one-row shape Gmail's plain-text part uses.
const FIXTURE_BODY = [
  '| Thank you for choosing Shell and using Shell EasyPay! Here\'s your detailed receipt. |',
  '| Payment Details / Renseignements sur le paiement |',
  '| Card Issuer / Émetteur de carte: | Mastercard |',
  '| Authorization / Autorisation: | 000000 |',
  '| Card Number / Numéro de carte: | 0000 |',
  '| Approved Amount / Montant approuvé: | $53.64 / 53,64 $ |',
  '| Reference / Référence: | 000000000000000000 |',
  '| Receipt / Reçu |',
  '| WELCOME Shell Canada 100 HWY 5 V0E 1A1 Little Fort BC (250) 555 - 0101 Bronze PUMP No. 04 LITRES 30.150 PRICE/L $1.779 TOTAL FUEL $53.64 -------- TOTAL SALE $53.64 Generic Mobi $53.64 FUEL INCLUDES GST - Fuel $2.55 No. 000000000 RT0001 Generic Mobile XXXXXXXXXXXX0000 Cloud 09/01/2026 12:31:59 I agree to pay the above Total Amount according to Card Issuer Agreement. Term: 0000-0000 Appr: 000000000000000000 Shell Term: C00000 Reference: 000000000 YOUR OPINION COUNTS www.shell.ca/opinion THANK YOU Questions? Call 1-800-661-1600 STORE: C00000 TRAN: 000000 9/1/2026 12:34:35 |'
].join('\n');

const EXPECTED_SLICE =
  'WELCOME Shell Canada 100 HWY 5 V0E 1A1 Little Fort BC (250) 555 - 0101 Bronze ' +
  'PUMP No. 04 LITRES 30.150 PRICE/L $1.779 TOTAL FUEL $53.64';

const EMAIL_MS = 1788291581000;

function pad2(n) {
  return String(n).padStart(2, '0');
}

function utcDate(ms) {
  const d = new Date(ms);
  return `${d.getUTCFullYear()}/${pad2(d.getUTCMonth() + 1)}/${pad2(d.getUTCDate())}`;
}

/**
 * Loads the real .gs into a fresh VM context.
 *
 * @param {{secret?: string|null, messages?: object[], url?: string}} options
 */
function loadScript(options = {}) {
  const secret = options.secret === undefined ? 'test-secret' : options.secret;
  const messages = options.messages || [];
  const url = options.url === undefined ? 'https://script.google.com/macros/s/abc/exec' : options.url;

  const properties = {};
  if (secret !== null) properties.ZOOMIES_SECRET = secret;
  const searches = [];
  const logs = [];

  const thread = { getMessages: () => messages };
  const sandbox = {
    PropertiesService: {
      getScriptProperties: () => ({
        getProperty: (key) => (key in properties ? properties[key] : null),
        setProperty: (key, value) => {
          properties[key] = value;
        }
      })
    },
    GmailApp: {
      search: (query, start, max) => {
        searches.push({ query, start, max });
        return messages.length ? [thread] : [];
      }
    },
    ContentService: {
      MimeType: { JSON: 'application/json' },
      createTextOutput: (text) => ({
        text,
        mimeType: null,
        setMimeType(mime) {
          this.mimeType = mime;
          return this;
        }
      })
    },
    Utilities: {
      formatDate: (date, _tz, format) => {
        const d = new Date(date);
        if (format === 'yyyy/MM/dd') return utcDate(d.getTime());
        return d.toISOString();
      },
      getUuid: () => 'test-uuid'
    },
    Logger: {
      log: (message) => logs.push(String(message))
    },
    ScriptApp: {
      getService: () => ({ getUrl: () => url })
    }
  };
  vm.createContext(sandbox);
  vm.runInContext(fs.readFileSync(SCRIPT_PATH, 'utf8'), sandbox);
  return { sandbox, properties, searches, logs };
}

function emailMessage({ id = 'msg-1', from = 'Shell <do-not-reply@shell.com>', dateMs = EMAIL_MS, body = FIXTURE_BODY } = {}) {
  return {
    getId: () => id,
    getFrom: () => from,
    getDate: () => new Date(dateMs),
    getPlainBody: () => body
  };
}

function callDoGet(loaded, params = {}) {
  const output = loaded.sandbox.doGet({ parameter: params });
  return JSON.parse(output.text);
}

test('missing key is unauthorized', () => {
  const loaded = loadScript({ messages: [emailMessage()] });
  const body = callDoGet(loaded);
  assert.deepEqual(body, { ok: false, error: 'unauthorized' });
});

test('wrong key is unauthorized', () => {
  const loaded = loadScript({ messages: [emailMessage()] });
  const body = callDoGet(loaded, { key: 'nope' });
  assert.deepEqual(body, { ok: false, error: 'unauthorized' });
});

test('unset secret rejects even a matching-looking key', () => {
  const loaded = loadScript({ secret: null, messages: [emailMessage()] });
  const body = callDoGet(loaded, { key: 'undefined' });
  assert.deepEqual(body, { ok: false, error: 'unauthorized' });
});

test('returns the fuel slice and times of a receipt', () => {
  const loaded = loadScript({ messages: [emailMessage()] });
  const body = callDoGet(loaded, { key: 'test-secret' });

  assert.equal(body.ok, true);
  assert.equal(body.version, 1);
  assert.equal(body.truncated, false);
  assert.equal(body.receipts.length, 1);

  const receipt = body.receipts[0];
  assert.equal(receipt.id, 'msg-1');
  assert.equal(receipt.emailMs, EMAIL_MS);
  assert.equal(receipt.text, EXPECTED_SLICE);
  assert.equal(receipt.times[0], '09/01/2026 12:31:59');

  for (const secret of ['XXXX', 'Card', 'Appr', 'Reference']) {
    assert.ok(!receipt.text.includes(secret), `slice must not contain ${secret}`);
  }
});

test('the one-token-per-line body shape yields the same slice', () => {
  const receiptLine = FIXTURE_BODY.split('\n').find((line) => line.includes('WELCOME'));
  const reflowed = receiptLine.replace(/ /g, '\n\n');
  const body = FIXTURE_BODY.replace(receiptLine, () => reflowed);

  const loaded = loadScript({ messages: [emailMessage({ body })] });
  const receipt = callDoGet(loaded, { key: 'test-secret' }).receipts[0];

  assert.equal(receipt.text, EXPECTED_SLICE);
  assert.equal(receipt.times[0], '09/01/2026 12:31:59');
});

test('a forwarded copy from another sender is excluded', () => {
  const forwarded = emailMessage({ id: 'fwd-1', from: 'Someone <someone@example.com>' });
  const loaded = loadScript({ messages: [forwarded] });
  const body = callDoGet(loaded, { key: 'test-secret' });

  assert.equal(body.ok, true);
  assert.deepEqual(body.receipts, []);
});

test('since filters older mail and adds an after: term to the query', () => {
  const since = 1788200000000;
  const older = emailMessage({ id: 'old', dateMs: since - 1000 });
  const newer = emailMessage({ id: 'new', dateMs: since + 1000 });
  const loaded = loadScript({ messages: [older, newer] });

  const body = callDoGet(loaded, { key: 'test-secret', since: String(since) });

  assert.deepEqual(body.receipts.map((r) => r.id), ['new']);
  assert.equal(loaded.searches.length, 1);
  assert.ok(
    loaded.searches[0].query.includes('after:' + utcDate(since - 86400000)),
    `query was: ${loaded.searches[0].query}`
  );
});

test('a body without WELCOME returns text null', () => {
  const loaded = loadScript({ messages: [emailMessage({ body: 'Hello, this is not a receipt.' })] });
  const receipt = callDoGet(loaded, { key: 'test-secret' }).receipts[0];
  assert.equal(receipt.text, null);
});

test('showZoomiesLink logs the link when deployed', () => {
  const loaded = loadScript({ url: 'https://script.google.com/macros/s/abc/exec' });
  loaded.sandbox.showZoomiesLink();
  assert.ok(loaded.logs.some((line) => line.endsWith('?key=test-secret')));
});

test('showZoomiesLink hints at deploying when there is no URL', () => {
  const loaded = loadScript({ url: '' });
  loaded.sandbox.showZoomiesLink();
  assert.ok(loaded.logs.some((line) => /Deploy/i.test(line)));
});
