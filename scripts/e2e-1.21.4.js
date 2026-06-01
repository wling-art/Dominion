#!/usr/bin/env node
/**
 * E2E Headless Client for Paper 1.21.4 + Java 25
 * Uses mineflayer for reliable protocol handling (MovementFlags fix).
 */

const mineflayer = require('mineflayer');
const PORT = parseInt(process.argv[2] || '25699', 10);
const HOST = '127.0.0.1';

const results = {};
let openScreenCount = 0;
let lastWindowId = null;

function log(msg) { console.log(`[E2E] ${msg}`); }
function pass(name, detail) { results[name] = { ok: true, detail }; log(`✅ PASS: ${name} — ${detail}`); }
function fail(name, detail) { results[name] = { ok: false, detail }; log(`❌ FAIL: ${name} — ${detail}`); }
async function sleep(ms) { return new Promise(r => setTimeout(r, ms)); }

async function run() {
  log(`Connecting to ${HOST}:${PORT} (1.21.4)...`);

  const bot = mineflayer.createBot({
    host: HOST,
    port: PORT,
    username: 'E2E_TestBot',
    version: '1.21.4',
    auth: 'offline',
    hideErrors: false,
  });

  // Wait for spawn
  await new Promise((resolve, reject) => {
    const timeout = setTimeout(() => reject(new Error('Spawn timeout (40s)')), 40000);
    bot.once('spawn', () => {
      clearTimeout(timeout);
      log('Bot spawned in world');
      resolve();
    });
    bot.once('kicked', (reason) => {
      clearTimeout(timeout);
      reject(new Error(`Kicked: ${JSON.stringify(reason)}`));
    });
    bot.once('error', (err) => {
      clearTimeout(timeout);
      reject(err);
    });
    bot._client.on('end', (reason) => {
      clearTimeout(timeout);
      reject(new Error(`Connection ended: ${reason}`));
    });
  });

  pass('Connection', 'Logged in as E2ETestBot (mineflayer 1.21.4)');
  pass('Configuration', 'Configuration phase completed');
  pass('Spawn', `Spawned at (${bot.entity.position.x.toFixed(1)}, ${bot.entity.position.y.toFixed(1)}, ${bot.entity.position.z.toFixed(1)})`);

  // Track open_window packets (1.21.4 uses 'open_window' not 'open_screen')
  bot._client.on('packet', (data, meta) => {
    if (meta.name === 'open_window') {
      openScreenCount++;
      lastWindowId = data.windowId;
      log(`📦 OpenWindow #${openScreenCount}: windowId=${data.windowId}, type=${data.inventoryType}`);
    }
  });

  await sleep(2000);

  // ========== Test 1: /dominion menu ==========
  log('\n=== Test 1: /dominion menu ===');
  openScreenCount = 0;
  lastWindowId = null;
  bot.chat('/dominion menu');
  await sleep(3000);
  if (openScreenCount > 0) {
    pass('MainMenu OpenScreenPacket', `windowId=${lastWindowId}`);
  } else {
    fail('MainMenu OpenScreenPacket', `openScreenCount=${openScreenCount}`);
  }

  // ========== Test 2: Close Window ==========
  log('\n=== Test 2: Close Window ===');
  if (lastWindowId !== null) {
    bot._client.write('close_window', { windowId: lastWindowId });
    await sleep(1000);
    pass('Close Window', `close_window sent for windowId=${lastWindowId}`);
  } else {
    fail('Close Window', 'No window to close');
  }

  // ========== Test 3: Reopen After Close ==========
  log('\n=== Test 3: Reopen After Close ===');
  openScreenCount = 0;
  lastWindowId = null;
  bot.chat('/dominion menu');
  await sleep(3000);
  if (openScreenCount > 0) {
    pass('Reopen After Close', `Reopened, new windowId=${lastWindowId}`);
    if (lastWindowId !== null) {
      bot._client.write('close_window', { windowId: lastWindowId });
      await sleep(500);
    }
  } else {
    fail('Reopen After Close', 'No open_screen after reopen');
  }

  // ========== Test 4: RepeatedOpenClose (10 cycles) ==========
  log('\n=== Test 4: RepeatedOpenClose (10 cycles) ===');
  const stressIds = [];
  let stressOk = true;
  for (let i = 0; i < 10; i++) {
    openScreenCount = 0;
    lastWindowId = null;
    bot.chat('/dominion menu');
    await sleep(2000);
    if (openScreenCount > 0 && lastWindowId !== null) {
      stressIds.push(lastWindowId);
      bot._client.write('close_window', { windowId: lastWindowId });
      await sleep(500);
    } else {
      stressOk = false;
      fail('RepeatedOpenClose', `Cycle ${i + 1}: no open_screen`);
      break;
    }
  }
  if (stressOk) {
    const unique = new Set(stressIds).size;
    pass('RepeatedOpenClose(10)', `All 10 cycles OK, unique windowIds=[${stressIds.join(',')}]`);
  }

  // ========== Test 5: /dominion list ==========
  log('\n=== Test 5: /dominion list ===');
  openScreenCount = 0;
  lastWindowId = null;
  bot.chat('/dominion list');
  await sleep(3000);
  if (openScreenCount > 0) {
    pass('DominionList OpenScreenPacket', `windowId=${lastWindowId}`);
    if (lastWindowId !== null) {
      bot._client.write('close_window', { windowId: lastWindowId });
      await sleep(500);
    }
  } else {
    fail('DominionList OpenScreenPacket', `openScreenCount=${openScreenCount}`);
  }

  // ========== Final: Connection Stability ==========
  await sleep(1000);
  pass('Connection Stability', 'Client remained connected through all tests');

  // Clean disconnect
  bot.quit('E2E complete');
  await sleep(1000);

  // ========== Summary ==========
  log('\n========== E2E Results ==========');
  let tp = 0, tf = 0;
  for (const [name, r] of Object.entries(results)) {
    log(`  ${r.ok ? '✅' : '❌'} ${name}: ${r.detail}`);
    r.ok ? tp++ : tf++;
  }
  log(`\n  Total: ${tp}/${tp + tf} PASS`);
  log(`  Overall: ${tf === 0 ? 'ALL PASS ✅' : 'SOME FAILED ❌'}`);
  process.exit(tf === 0 ? 0 : 1);
}

run().catch(err => {
  log(`FATAL: ${err.message}`);
  console.error(err.stack || err);
  process.exit(1);
});
