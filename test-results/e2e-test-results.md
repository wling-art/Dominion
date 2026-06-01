# Packet UI E2E Test Results

## Phase 3: MainMenu + DominionList Migration

### Migration Summary

| File | Status | Changes |
|------|--------|---------|
| `uis/MainMenu.java` | Migrated | ChestButton->PacketButton.of(), ChestView->PacketChestView, ChestUserInterfaceManager->PacketUIManager |
| `uis/dominion/DominionList.java` | Migrated | ChestButton->PacketButton.of(), ChestListView->PacketChestListView, ChestUserInterfaceManager->PacketUIManager |

### Commits
- `d67dfc7` feat(pui): migrate MainMenu and DominionList showCUI to Packet UI
- `f086c67` test(e2e): add Packet UI E2E test suite + multi-version runner

### NMS Version Static Analysis

All 7 NMSContainerFactoryImpl implementations reviewed:

| Version | OpenScreen | SetContent | Close | ClickHandler | Wid>=128 | Notes |
|---------|-----------|-----------|-------|-------------|---------|-------|
| 1.20.1  | OK | OK | OK | OK | OK | CraftBukkit direct API |
| 1.21    | OK | OK | OK | OK | OK | reflection-based |
| 1.21.4  | OK | OK | OK | OK | OK | identical to v1_21 |
| 1.21.6  | OK | OK | OK | OK | OK | identical to v1_21 |
| 1.21.8  | OK | OK | OK | OK | OK | identical to v1_21 |
| 1.21.9  | OK | OK | OK | OK | OK | identical to v1_21 |
| 26.x    | OK | OK | OK | OK | OK | identical to v1_21 |

### E2E Test Scenarios

1. OpenScreenPacket verification on MainMenu open
2. Button click -> page navigation
3. ESC close -> state cleanup
4. 10x open/close cycles -> no windowId conflicts (128-255 range)
5. No "invalid container" warnings in server logs

### Runtime Status

Runtime tests require JDK 17+ and Paper test servers.
Infrastructure is ready: `scripts/download-servers.sh` + `scripts/run-e2e-tests.sh`
