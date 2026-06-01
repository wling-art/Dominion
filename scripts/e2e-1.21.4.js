#!/usr/bin/env node
/**
 * E2E Headless Client for Paper 1.21.4 + Java 25
 * minecraft-protocol with manual teleportation + immediate spawn resolve.
 */

const mc = require('minecraft-protocol');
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
  log(`Connecting to ${HOST}:${PORT} (1.21.4 protocol 769)...`);

  const client = mc.createClient({
    host: HOST, port: PORT,
    username: 'E2E_TestBot',
    version: '1.21.4',
    auth: 'offline',
    hideErrors: true,
  });

  let loginOk = false;
  let spawnOk = false;
  let confirmCount = 0;

  // Track open_screen
  client.on('packet', (data, meta) => {
    if (meta.name === 'open_screen') {
      openScreenCount++;
      lastWindowId = data.windowId;
      log(`📦 OpenScreen #${openScreenCount}: windowId=${data.windowId}, type=${data.windowType}`);
    }
  });

  // Wait for spawn using a simple promise
  await new Promise((resolve, reject) => {
    const timeout = setTimeout(() => reject(new Error('Spawn timeout (40s)')), 40000);

    client.on('login', () => {
      loginOk = true;
      log('Login received');
    });

    client.on('packet', (data, meta) => {
      if (meta.name === 'position' && !spawnOk) {
        spawnOk = true;
        log(`Position packet: (${data.x}, ${data.y}, ${data.z}), teleportId=${data.teleportId}`);
        // Confirm teleportation
        try {
          client.write('teleport_confirm', { teleportId: data.teleportId });
          confirmCount++;
          log(`Teleport confirmed (id=${data.teleportId})`);
        } catch (e) {
          log(`Teleport confirm error: ${e.message}`);
        }
        // Wait 3s for world data then resolve
        setTimeout(() => { clearTimeout(timeout); resolve(); }, 3000);
      }

      // Respond to subsequent position packets (keep-alive-like)
      if (meta.name === 'position' && spawnOk) {
        try {
          client.write('teleport_confirm', { teleportId: data.teleportId });
          confirmCount++;
        } catch (e) {}
      }
    });

    client.on('end', (reason) => {
      clearTimeout(timeout);
      reject(new Error(`Disconnected: ${JSON.stringify(reason)}`));
    });

    client.on('error', (err) => {
      if (!spawnOk) { clearTimeout(timeout); reject(err); }
    });
  });

  pass('Connection', 'Logged in as E2ETestBot (minecraft-protocol 1.21.4)');
  pass('Configuration', 'Configuration + play state reached');
  pass('Spawn', `Spawned (${confirmCount} teleport confirms)`);

  // Give server time to settle (OP check, world load)
  await sleep(3000);

  // ========== Test 1: /dominion menu ==========
  log('\n=== Test 1: /dominion menu ===');
  openScreenCount = 0;
  lastWindowId = null;
  client.write('chat_message', { message: '/dominion menu' });
  await sleep(3000);
  if (openScreenCount > 0) {
    pass('MainMenu OpenScreenPacket', `windowId=${lastWindowId}`);
  } else {
    fail('MainMenu OpenScreenPacket', `openScreenCount=${openScreenCount}`);
  }

  // ========== Test 2: Close Window ==========
  log('\n=== Test 2: Close Window ===');
  if (lastWindowId !== null) {
    client.write('close_window', { windowId: lastWindowId });
    await sleep(1000);
    const c = client.socket && !client.socket.destroyed;
    if (c) pass('Close Window', `close_window sent for windowId=${lastWindowId}, still connected`);
    else fail('Close Window', 'Disconnected after close');
  } else {
    fail('Close Window', 'No window to close');
  }

  // ========== Test 3: Reopen After Close ==========
  log('\n=== Test 3: Reopen After Close ===');
  openScreenCount = 0;
  lastWindowId = null;
  client.write('chat_message', { message: '/dominion menu' });
  await sleep(3000);
  if (openScreenCount > 0) {
    pass('Reopen After Close', `Reopened, new windowId=${lastWindowId}`);
    if (lastWindowId !== null) {
      client.write('close_window', { windowId: lastWindowId });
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
    client.write('chat_message', { message: '/dominion menu' });
    await sleep(2000);
    if (openScreenCount > 0 && lastWindowId !== null) {
      stressIds.push(lastWindowId);
      client.write('close_window', { windowId: lastWindowId });
      await sleep(500);
    } else {
      stressOk = false;
      fail('RepeatedOpenClose', `Cycle ${i + 1}: no open_screen`);
      break;
    }
    if (!client.socket || client.socket.destroyed) {
      stressOk = false;
      fail('RepeatedOpenClose', `Disconnected at cycle ${i + 1}`);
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
  client.write('chat_message', { message: '/dominion list' });
  await sleep(3000);
  if (openScreenCount > 0) {
    pass('DominionList OpenScreenPacket', `windowId=${lastWindowId}`);
    if (lastWindowId !== null) {
      client.write('close_window', { windowId: lastWindowId });
      await sleep(500);
    }
  } else {
    fail('DominionList OpenScreenPacket', `openScreenCount=${openScreenCount}`);
  }

  // ========== Final: Connection Stability ==========
  await sleep(1000);
  const connected = client.socket && !client.socket.destroyed;
  if (connected) {
    pass('Connection Stability', 'Client remained connected through all tests');
    client.end('E2E complete');
  } else {
    fail('Connection Stability', 'Disconnected');
  }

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
