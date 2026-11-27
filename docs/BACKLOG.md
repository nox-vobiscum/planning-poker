# Backlog

This backlog collects future improvements and nice-to-haves. Priorities are indicative:
- **P1** high – near-term value / risk
- **P2** medium – useful, not urgent
- **P3** low – nice to have / polish

Status tags:
- ✅ Done
- 🚧 In progress
- ⏳ Planned
- 💤 Parked

---

## DEVENV-001 — Native Linux migration findings (3.3B–3.3D.2)

Evidence baseline: `main`, `cf79446dc9c1a0e5f2811e5d035e5dd8060669b5`, verified 2026-11-27/28. Existing P1/P2/P3 priorities are unchanged; the follow-ups below await separate prioritization and implementation approval.

### Verified environment and execution results
- Native Ubuntu 26.04.1 LTS / WSL2, OpenJDK/Javac 25.0.5.1, Maven 3.9.11 through the existing Maven Wrapper (wrapper 3.3.2), Node.js 22.22.1 and npm 9.2.0. Java compiler release is 25; no vendor/patch pin is declared.
- Project/plugin dependencies were prepared through the wrapper; `npm ci --no-audit --no-fund` installed the locked project-local dependencies. Playwright 1.65.1 and TypeScript 5.6.3 match `package-lock.json`. Playwright supports Ubuntu 26.04; installed Chromium, Firefox and WebKit passed local browser smokes.
- Complete offline `./mvnw -o -B --no-transfer-progress clean verify`: 68 Java tests in 11 suites, zero failures/errors/skips, successful Spring Boot JAR creation and repackaging. Existing menu contracts, E2E helper guardrail and TypeScript checks also passed.
- Playwright consolidated result: **317 passed, 1 failed, 28 skipped across 346 selected cases**. This combines multiple runs, not a single green regression. The initial run had 263 passes, 2 failures and 81 skips; Firefox/WebKit were gated by the failed Matrix-Chromium dependency. A separate browser run and a corrected dependency run completed coverage. An intermediate 12 geometry failures were caused by separate temporary output directories lacking Chromium reference measurements; all geometry comparisons subsequently passed. The topic-toggle failure passed on repetition. Browser-conditional skips account for the final 28 skips.
- Seven production spec files (`tests/prod-*.spec.ts`), each declaring one test case (7 cases in the configured Chromium project), domain-cutover checks, real FTPS integration and legacy SeleniumIT were excluded. The remaining failed Playwright case was diagnosed as the focus-test precondition issue below; the matrix must not be reported as unconditionally green.

### Confirmed test defects and minimum corrective scope
- **Focus-resync precondition:** `tests/vote-change.spec.ts:30` failed in 3/3 focused Chromium repetitions. In loopback-only networking, Chromium and WebKit reported `navigator.onLine=false`, so `room.js` correctly took its existing offline wake branch and sent no sync messages. Firefox reported `true` in the same namespace and sent `ping` plus two `requestSync` messages. The offline guard predates the unconditional test assertion (commits `e03667d` and `03a3622`). Follow-up: make online/offline expectations explicit in the test while preserving the element-focus and authenticated-wake checks. No Linux/WSL application defect was established.
- **Topic-toggle assertion race:** `tests/menu-toggle-presentation.spec.ts:92` passed 3/3 focused repetitions, but one of three short event diagnostics captured a stale `guestBefore=true` followed by the correct server-driven `false` after the host restored the setting. The guest checkbox remained disabled. The assertion can mistake an asynchronous server update for an unauthorized guest mutation. Follow-up: wait until the guest reflects the restored host state before capturing the baseline and checking that a guest click changes nothing. No guest-permission defect or WSL-specific cause was established.

### Environmental findings and reusable verification approach
- `dependency:go-offline` alone did not populate all runtime-selected lifecycle artifacts. Actual offline failures required `org.apache.maven.surefire:surefire-junit-platform:3.5.6`, then `org.junit.platform:junit-platform-launcher:6.0.3`. Resolve these and their required transitive dependencies with wrapper `dependency:get` in a separate download phase; only fetch further artifacts when an offline lifecycle identifies them as missing.
- Tests/application ran in a temporary `unshare --user --map-root-user --net` namespace with only loopback enabled and no external route. Loopback TCP and application WebSockets worked; a reserved TEST-NET connection failed with `Network is unreachable`. This blocked production application, production FTPS and analytics traffic independently of feature flags.
- Use a sanitized `env -i` process environment, loopback application binding, FTPS host `127.0.0.1` with a non-production port/base directory and empty credentials, and explicit existing Maven cache/user-home paths. The mapped user otherwise makes Java look for `/root/.m2`. Keep downloads outside the isolated execution phase; do not disable security controls or rely solely on persistence flags.
- Task-created processes and build/diagnostic artifacts were removed after verification; tracked files, branch and HEAD stayed unchanged throughout those checkpoints.

### Technical debt and excluded integration coverage
- **Docker:** not required for native local development, Java tests or Playwright verification; no Testcontainers or container test services were found. The existing `Dockerfile` and `koyeb.yaml` remain relevant to Koyeb production container packaging. Compose is only an optional documentation example, not a checked-in local requirement.
- **Storage configuration:** no JDBC/JPA/H2/PostgreSQL dependencies or required database were found. H2 settings in the test/E2E profiles and commented Neon configuration are obsolete/unimplemented debt. FTPS/JSON remains the real persistent-room backend; the E2E profile inherits FTPS configuration. `app.storage.mode=local` is not a complete replacement backend because no alternative `RoomStore` exists. Follow-up: reconcile obsolete configuration without adding a database dependency.
- **FTPS coverage gap:** mocked storage tests passed, but no real FTPS protocol/persistence integration was performed. Any future integration verification needs a separately scoped isolated test service/account, never production credentials. Snapshot wiring and persistence acceptance remain owned by the existing P2 snapshotter item below.
- **npm/helper portability:** `cross-env` is referenced but absent from the manifest/lockfile; some E2E scripts and tunnel cleanup invoke global `mvn`. Use the existing wrapper consistently and either remove unnecessary convenience dependencies or declare them in a separately scoped change. Windows-specific browser/clipboard helpers and the PowerShell port script remain optional; tunnel helpers may download Cloudflared and are outside isolated regression.
- **Checkout/hooks:** `mvnw` is executable and LF-only at the evidence baseline, but `.gitattributes` lacks explicit wrapper LF protection and contains a joined malformed rule. The tracked pre-push hook is non-executable. Follow-up: repair attributes/hook portability without changing application behavior.
- **Documentation/CI:** the documented Node.js 18+ minimum is outdated; locked Playwright requires Node >=20 and CI uses Node 22. The Java CI job packages with `-DskipTests`, so it does not execute the verified Java regression. Follow-up: reconcile tooling documentation and make Java test execution an explicit CI gate. Production-only E2E CI is not evidence of isolated local regression.

### PO decision — remove obsolete Selenium in a separate cleanup
- Selenium is obsolete and shall be removed; this checkpoint records the decision only.
- Before removal, inspect remaining SeleniumIT coverage and preserve any relevant unique behavior through Playwright where necessary.
- Future cleanup scope: obsolete Selenium tests, exclusively Selenium-related dependencies (including WebDriverManager where exclusive), configuration and documentation references. Preserve shared test infrastructure and unrelated dependencies.
- Do not execute SeleniumIT or remove Selenium as part of migration documentation/verification. The future cleanup needs its own scope and acceptance checks.

---

## [P2] Debounced room snapshotter & unified mutation hooks ⏳
**Goal:** Persist a debounced snapshot of the live room state on relevant mutations (topic, votes, join/leave/rename, settings), avoiding excessive writes.

**Migration evidence (DEVENV-001):** `RoomSnapshotter` already exists, but no bean registration was found at `cf79446`; configuration flags alone do not establish active snapshot persistence. Reuse the existing class and consolidate its wiring and real persistence acceptance here rather than creating a duplicate migration item.

**Scope**
- Wire the existing `RoomSnapshotter` that wraps `saveFromLive(...)` with `debounceMs` (configurable).
- Single call site per mutation: `snapshotter.onChange(room, actor)`.
- Wire calls in `GameService` after: `setVote`, `saveTopic`, `clearTopic`, `setTopicEnabled`, `setSequence`, `setAutoRevealEnabled`, `setAllowSpecials`, `join`, `renameParticipant`, `kickParticipant`.
- Config via `application.properties`:
  - `features.persistentRooms.enabled=true|false`
  - `features.persistentRooms.snapshot.enabled=true|false`
  - `features.persistentRooms.snapshot.debounceMs=1500`

**Acceptance**
- When multiple mutations occur in rapid succession, at most one persisted snapshot per debounce window.
- Turning snapshot feature off results in zero persistence calls.
- No user-visible latency/regressions.

---

## [P3] JIRA base URL setting (per room, host-editable) ⏳
**Goal:** Allow hosts to set a room-local JIRA base URL (e.g. `https://yourcompany.atlassian.net/browse/`), used to auto-link issue keys entered as plain text.

**Scope**
- Room setting `jiraBaseUrl: string | null` (persisted with room).
- Host-only UI affordance (small “link” icon or “⋯” menu → “Set JIRA base URL…”).
- Safe parsing/normalization (ensure trailing slash).
- When user enters a **full** JIRA link: keep current behavior (extract key, display key, link to full URL).
- When user enters **just a key**: if `jiraBaseUrl` exists → link to `<base><KEY>`; otherwise display plain key.

**Acceptance**
- No global instance config required; each room can differ.
- Works with arbitrary JIRA instances (cloud/on-prem).
- Respects permissions (only host can change base URL).

---

## [P3] Security probe endpoints (opt-in, dev-only) ⏳
**Goal:** Provide optional hashing/diagnostic endpoints behind a feature flag for local/testing only.

**Scope**
- Protected endpoints (e.g., `/diag/security/hash`) enabled only with a dedicated flag and non-prod profile.
- Rate-limited, no secrets in logs.
- Clear documentation/warnings.

**Acceptance**
- Never enabled in `prod` without explicit flag.
- Useful timing/hash diagnostics for developers.

---

## Parking lot / Ideas
- Multi-tracker link patterns (JIRA + others) using a pluggable regex map per room (low priority).
- Visual diff/“last change by …” badges for topic changes (host-only preview).
