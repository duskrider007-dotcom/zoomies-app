'use strict';

// Entry point so `node --test tools/shell-receipts/test/` works on Node versions that treat a
// directory argument as a module path rather than a folder to scan (Node 22 does the latter only
// for file/glob arguments). Keeping the real tests in shell_receipts.test.js means editors and
// `node --test tools/shell-receipts/test/*.test.js` find them normally.
require('./shell_receipts.test.js');
