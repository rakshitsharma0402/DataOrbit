# V2 user interface: design system principles and page inventory

- Status: Draft for M1 (V2 M0 output)
- Issue: #93
- Book references: sections 2.4, 8.4, 8.11, 8.12, 9.3 to 9.9; Appendix A entries 51, 58 and 74
- Decision: [ADR-0014](../../adr/0014-new-design-system-and-ui-per-milestone.md)

M0 has no screens. It drafts the principles of the v2 design system and the inventory of pages, so that M1 can build the system and shell and each later milestone knows which pages it adds.

## 1. Design system principles

1. **One product, one system.** Every page uses the same tokens (colour, spacing, type scale, radius, elevation) and the same components. No page defines its own button, table or dialog.
2. **Truth before decoration.** The UI shows the state the server has recorded. Progress is shown as a percentage only when the server measured it; otherwise as the current step (V1 rule). A lost response leads to a status check, never to an invented failure.
3. **States are distinct and named.** Upload state, job state and disposition are never merged into one badge. Each has its own label, colour and icon, and colour is never the only signal.
4. **Accessible by default (WCAG 2.2 AA).** Every interaction works with the keyboard alone, with a visible focus ring. Controls have accessible names, forms announce errors next to the field and in a summary, and live regions announce job changes without stealing focus. Text contrast is at least 4.5:1 and non-text contrast 3:1, in both themes.
5. **Light and dark themes** from the same tokens, following the operating system by default with a manual switch.
6. **Safe actions.** Destructive and irreversible actions (delete, close as failed, retry after review) need a confirmation that names the object and the consequence. Nothing destructive is a single click.
7. **Calm density.** Tables and detail pages favour scanning: aligned numbers, sizes in decimal units with exact bytes on hover, times in the user's local time zone with the UTC instant available.
8. **Live, then reconciled.** Pages update from WebSocket events, and re-fetch through REST after a reconnect. A small indicator shows when live updates are paused.
9. **English first, ready for more.** All user-facing text lives in message catalogues, not in components, so other languages can be added later (book 8.12).
10. **Errors are useful and safe.** Messages come from stable error codes with a plain sentence and the correlation ID, never stack traces or paths.

## 2. Page inventory

| Area | Page | Main content | Milestone |
|---|---|---|---|
| Shell | Login | Username, password, rate-limit message | M1 |
| Shell | Application frame | Navigation, workspace switcher, account menu, theme switch, live-update indicator | M1 |
| Shell | Workspace settings | Name, members and roles (administrators) | M1 |
| Shell | Platform administration | Accounts and workspaces (platform administrators) | M1 |
| Catalog | Asset list | Search, filters (tag, type, owner, state), paging | M2 |
| Catalog | Asset page | Metadata, tags, owner, versions table, delete | M2 |
| Catalog | Version page | Schema, schema changes, format and dialect, size, SHA-256, tier and policy revision, download | M2 (quality and lineage tabs added in M3 and M5) |
| Ingestion | New ingestion | File choice, target asset, declared format and dialect with detected suggestion, upload progress | M3 |
| Ingestion | Ingestion requests | List with upload state, job state and disposition as separate columns | M3 |
| Ingestion | Request detail | Steps with live progress, validation issues, quality report, profile, quarantine expiry | M3 |
| Operations | Review queue | Stuck uploads, jobs and maintenance tasks with confirmed review actions (administrators) | M3 |
| Pipelines | Pipeline list | Name, active version, schedule, last run state | M4 |
| Pipelines | Pipeline page | Definition (YAML or JSON) with validation results, read-only graph, versions, schedules | M4 |
| Pipelines | Run detail | Steps with states, attempts, timings, outputs, safe diagnostics | M4 |
| Lineage | Lineage graph | Upstream and downstream of a version, with a text alternative | M5 |
| Delivery | Export dialog and history | Destination, status, size, checksum | M5 |
| Governance | Audit log | Filters by actor, action, resource and date (administrators) | M5 |
| Overview | Overview page | Assets, recent ingestion, pipeline status, recent failures, quality results, storage use, health | M5 |

## 3. What M1 builds first

Built in #99 (`frontend/src/v2/`). Two items moved: the account search behind "Add member" (M1 adds members by account ID, which platform administrators see in Administration) and sorting on server-paged tables wait for the list endpoints of later milestones.

The tokens and themes; the components every later page needs (button, link, text and select inputs, checkbox, radio, table with paging and sorting, tabs, dialog and confirmation, toast, status badge, empty and error states, skeleton loading); the login page; the application frame; workspace settings. Each component has unit tests that include keyboard and accessibility checks.

## 4. Pipeline pages (M4)

Built in #117 (`frontend/src/v2/pages/pipelines/`). The graph is the one the server draws from the stored definition; the page only places it in columns (inputs, nodes after what they read or wait for, outputs) and always shows it a second time as a text list in plan order. The list reads each pipeline's schedules and last run with one request each per row (at most 25 rows a page); a summary in the list endpoint can replace these requests if lists grow. Activating a version is behind a confirmation because it replaces the schedules.
