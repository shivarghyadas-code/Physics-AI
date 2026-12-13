'use strict';
// The computer version uses the very same screen as the phone app: copy it in before running or building.
const fs = require('fs');
const path = require('path');
const from = path.join(__dirname, '..', 'app', 'src', 'main', 'assets');
const to = path.join(__dirname, 'web');
fs.rmSync(to, { recursive: true, force: true });
fs.cpSync(from, to, { recursive: true });
console.log('Screen copied from the phone app:', fs.readdirSync(to).join(', '));
