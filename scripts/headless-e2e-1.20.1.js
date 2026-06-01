#!/usr/bin/env node
/**
 * E2E Headless Client for Paper 1.20.1 + Java 25
 * Uses mineflayer for reliable protocol handling.
 * 
 * Tests: login, packet UI (chest), packet list, stress test.
 */

const mineflayer = require('mineflayer');
const PORT = parseInt(process.argv[2] || '25651', 10);
const HOST = '127.0.0.1';

const results = {};
let openScreenCount = 0;
let lastWindowId = null;

function log(msg) { console.log(`[E2E] ${msg}`); }
function pass(name, detail) { results[name] = { ok: true, detail }; log(`PASS: ${name} -- ${detail}`); }
function fail(name, detail) { results[name] = { ok: false, detail }; log(`FAIL: ${name} -- ${detail}`); }
async function sleep(ms) { return new Promise(r => setTimeout(r, ms)); }

async function run() {
  log(`Connecting to ${HOST}:${PORT} (1.20.1, protocol 763)...`);

  const bot = mineflayer.createBot({
    host: HOST,
    port: PORT,
    username: 'E2E_TestBot',
    version: '1.20.1',
    auth: 'offline',
    hideErrors: false,
  });

  // === Login ===
  await new Promise((resolve, reject) => {
    const timeout = setTimeout(() => reject(new Error('Login timeout (60s)')), 60000);
    bot.once('login', () => { clearTimeout(timeout); log('Login successful'); resolve(); });
    bot.once('kicked', (reason) => { clearTimeout(timeout); reject(new Error(`Kicked: ${JSON.stringify(reason)}`)); });
    bot.once('error', (err) => { clearTimeout(timeout); reject(err); });
  });
  pass('login', `Logged in as ${bot.username}`);

  // Wait for spawn
  await new Promise((resolve, reject) => {
    const timeout = setTimeout(() => reject(new Error('Spawn timeout (30s)')), 30000);
    bot.once('spawn', () => { clearTimeout(timeout); log('Spawned in world'); resolve(); });
  });
  pass('spawn', 'Bot spawned in world');

  // Wait a bit for server to stabilize
  await sleep(3000);

  // === Test 1: /dominion menu (Packet UI) ===
  log('Test 1: /dominion menu');
  await new Promise(async (resolve) => {
    const timeout = setTimeout(() => {
      fail('menu', 'No inventory window opened within 10s');
      resolve();
    }, 10000);

    bot.once('windowOpen', (window) => {
      clearTimeout(timeout);
      openScreenCount++;
      lastWindowId = window.id;
      pass('menu', `Inventory opened: "${window.title}" (id=${window.id}, slots=${window.slots.length})`);
      // Close it
      setTimeout(() => {
        try { bot.closeWindow(window); } catch(e) {}
        resolve();
      }, 1000);
    });

    bot.chat('/dominion menu');
  });

  await sleep(2000);

  // === Test 2: /dominion list (Packet UI) ===
  log('Test 2: /dominion list');
  await new Promise(async (resolve) => {
    const timeout = setTimeout(() => {
      fail('list', 'No inventory window opened within 10s');
      resolve();
    }, 10000);

    bot.once('windowOpen', (window) => {
      clearTimeout(timeout);
      openScreenCount++;
      lastWindowId = window.id;
      pass('list', `Inventory opened: "${window.title}" (id=${window.id}, slots=${window.slots.length})`);
      setTimeout(() => {
        try { bot.closeWindow(window); } catch(e) {}
        resolve();
      }, 1000);
    });

    bot.chat('/dominion list');
  });

  await sleep(2000);

  // === Test 3: Stress test (10x menu+list) ===
  log('Test 3: Stress test (10x menu+list cycles)');
  let stressErrors = 0;
  let stressSuccesses = 0;

  for (let i = 0; i < 10; i++) {
    if (!bot._client?.socket?.writable) {
      fail('stress', `Connection lost at cycle ${i}`);
      break;
    }

    try {
      await new Promise((resolve, reject) => {
        const timeout = setTimeout(() => {
          stressErrors++;
          log(`  Cycle ${i+1}/10: TIMEOUT (no window open)`);
          resolve(); // Don't reject, continue testing
        }, 8000);

        const onWindow = (window) => {
          clearTimeout(timeout);
          stressSuccesses++;
          log(`  Cycle ${i+1}/10: OK (window id=${window.id})`);
          try { bot.closeWindow(window); } catch(e) {}
          setTimeout(resolve, 500);
        };
        bot.once('windowOpen', onWindow);
        bot.chat('/dominion menu');
      });
    } catch(e) {
      stressErrors++;
      log(`  Cycle ${i+1}/10: ERROR ${e.message}`);
    }

    if (bot._client?.socket?.writable) {
      await new Promise((resolve) => {
        const timeout = setTimeout(() => {
          stressErrors++;
          log(`  Cycle ${i+1}/10 list: TIMEOUT`);
          resolve();
        }, 8000);

        const onWindow = (window) => {
          clearTimeout(timeout);
          stressSuccesses++;
          log(`  Cycle ${i+1}/10 list: OK (window id=${window.id})`);
          try { bot.closeWindow(window); } catch(e) {}
          setTimeout(resolve, 500);
        };
        bot.once('windowOpen', onWindow);
        bot.chat('/dominion list');
      });
    }

    await sleep(1000);
  }

  const stillConnected = bot._client?.socket?.writable || false;
  if (stressErrors === 0 && stillConnected) {
    pass('stress', `10 cycles OK (${stressSuccesses}/20 windows opened, still connected)`);
  } else if (stillConnected) {
    results['stress'] = { ok: stressErrors <= 2, detail: `${stressSuccesses}/20 windows opened, ${stressErrors} errors, still connected` };
    log(`stress: ${stressSuccesses}/20 windows opened, ${stressErrors} errors`);
  } else {
    fail('stress', `Connection lost. ${stressSuccesses}/20 windows, ${stressErrors} errors`);
  }

  // === Test 4: E2E plugin /test-packet-ui ===
  if (bot._client?.socket?.writable) {
    log('Test 4: /test-packet-ui');
    await new Promise((resolve) => {
      let uiCount = 0;
      const timeout = setTimeout(() => {
        if (uiCount === 0) {
          fail('e2e_ui', 'No UI windows from /test-packet-ui within 30s');
        } else {
          pass('e2e_ui', `${uiCount} UI windows opened`);
        }
        resolve();
      }, 30000);

      const onWindow = (window) => {
        uiCount++;
        log(`  e2e-ui window ${uiCount}: "${window.title}" (id=${window.id})`);
        try { bot.closeWindow(window); } catch(e) {}
      };
      bot.on('windowOpen', onWindow);
      bot.chat('/test-packet-ui 3');
      
      // If we get 3 windows within timeout, resolve early
      const checkDone = setInterval(() => {
        if (uiCount >= 3) {
          clearInterval(checkDone);
          clearTimeout(timeout);
          pass('e2e_ui', `${uiCount} UI windows opened successfully`);
          bot.removeListener('windowOpen', onWindow);
          resolve();
        }
      }, 1000);
    });
  }

  // === Test 5: E2E plugin /test-packet-list ===
  if (bot._client?.socket?.writable) {
    log('Test 5: /test-packet-list');
    await new Promise((resolve) => {
      const timeout = setTimeout(() => {
        fail('e2e_list', 'No list window within 10s');
        resolve();
      }, 10000);

      bot.once('windowOpen', (window) => {
        clearTimeout(timeout);
        pass('e2e_list', `List window: "${window.title}" (id=${window.id}, slots=${window.slots.length})`);
        try { bot.closeWindow(window); } catch(e) {}
        resolve();
      });

      bot.chat('/test-packet-list');
    });
  }

  // Final state
  results['connected'] = { ok: bot._client?.socket?.writable || false, detail: bot._client?.socket?.writable ? 'Still connected' : 'Disconnected' };

  // Cleanup
  try { bot.quit(); } catch(e) {}

  return results;
}

async function main() {
  log('=== E2E Test: Paper 1.20.1 + Java 25 ===');
  try {
    await run();
  } catch(e) {
    log(`FATAL: ${e.message}`);
    results['fatal'] = { ok: false, detail: e.message };
  }

  log('');
  log('=== Results ===');
  let total = 0, passed = 0;
  for (const [name, r] of Object.entries(results)) {
    const status = r.ok ? 'PASS' : 'FAIL';
    log(`  ${name}: ${status} -- ${r.detail}`);
    total++;
    if (r.ok) passed++;
  }
  log(`\n  Overall: ${passed}/${total} passed`);
  
  const allPass = Object.values(results).every(r => r.ok);
  log(`  Status: ${allPass ? 'ALL PASS' : 'SOME FAILED'}`);
  
  process.exit(allPass ? 0 : 1);
}

main();
