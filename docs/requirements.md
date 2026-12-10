# Requirements: Reshima

Status: Draft 4, 2026-12-06 (release markers aligned with ADR-018; hosting still open). Nothing is implemented yet.

## Purpose and sources

**Reshima** (רשימה, "list") is an Android app. A family (or any small group) keeps one shared
weekly shopping list. Members add items, the app catches duplicates and offers to raise the
quantity, everyone sees who added what, someone marks items as bought in the store, and every
week is kept in the history.

- Store name: "Reshima" (localized names in the store listing are decided at step 4d).
- Android application id: `io.github.shtaigen.shoppinglist`. It is permanent in Google Play
  and deliberately does not contain the store name, so the name can change later.

Requirement IDs (`LS-`, `IT-`, `FR-`, `BR-`, `NFR-`, `OQ-`, `L-`) are stable, so code and tests
can reference them.

Sources:
- **UB**: the user's brief (project description).
- **PD**: a project decision: an ADR in `docs/decisions.md`, a Flyway migration, or a decision
  agreed in review ("agreed in review").
- **GP**: a Google Play policy, checked in the official Play Console Help on 2026-11-16.

Markers: **[MVP]** is part of the home version, the first release (ADR-018); **[Store]** is needed only
for the Google Play release (roadmap Phase 4); **[Later]** is agreed but not in either release.

---

## 1. Actors and roles

Every person is a **user**, signed in with a Google account (ADR-006). There are no global
roles: roles exist only inside a group (a `membership`).

| Group role | Can see | Can do | Source |
|---|---|---|---|
| ADMIN | Everything in the group: lists, items, history, members, invites. | Everything a MEMBER can; create and revoke invites; change roles; remove members; rename the group; change the weekly schedule; edit and delete any item. | UB ("administrator, mother"), PD |
| MEMBER | The group's active list, history and member names. | Add items; mark items bought; change quantity of any item; edit and delete own items; copy items from history; leave the group. | UB, PD (agreed in review) |

- A user can belong to several groups, with a different role in each (UB, agreed in review).
- A group always has at least one ADMIN (BR-03).
- A user who is not a member of a group cannot see that the group exists (BR-01).

---

## 2. Concepts

- **Group**: a family or other small group. Has a name and a weekly schedule (BR-10).
- **Membership**: user + group + role (ADMIN or MEMBER).
- **Invite**: a code that lets a person join a group as a MEMBER (FR-06, FR-07).
- **Week list**: a list of items for one week. A group has exactly one ACTIVE list at any time;
  earlier lists are ARCHIVED and read-only.
- **Item**: name, quantity, unit, category, optional note, status (NEEDED or BOUGHT), who added
  it and when, who bought it and when.

### List lifecycle

| ID | From | To | Who | Trigger | Side effects |
|---|---|---|---|---|---|
| LS-01 | (none) | ACTIVE | System | A group is created (FR-04) | `closes_at` computed from the group schedule (BR-10) |
| LS-02 | ACTIVE | ARCHIVED | System | `closes_at` has passed (FR-20) | A new, empty ACTIVE list is created in the same transaction. Items stay in the archived list as they were, including NEEDED ones (BR-11). |

An ARCHIVED list never changes again (BR-12).

### Item lifecycle (active list only)

| ID | From | To | Who | Trigger |
|---|---|---|---|---|
| IT-01 | (none) | NEEDED | Any member | Adds an item (FR-13) or copies it from history (FR-19) |
| IT-02 | NEEDED | BOUGHT | Any member | Marks it bought (FR-15) |
| IT-03 | BOUGHT | NEEDED | Any member | Undoes the mark (FR-15) |
| IT-04 | NEEDED, BOUGHT | (deleted) | Author or ADMIN (BR-07) | Deletes it (FR-16) |

---

## 3. Functional requirements

Common errors (details in NFR-03): **400** validation; **401** no or invalid token; **403** the
caller's group role does not allow the operation; **404** the resource does not exist or the
caller is not a member of its group (BR-01); **409** a conflict (BR-03, BR-12, BR-14) or a
duplicate (BR-06).

### Account
| ID | Requirement | Source |
|---|---|---|
| FR-01 [MVP] | **Sign in** with a Google account. On the first authenticated request the backend creates the user from the token (Firebase uid, email, display name; fallback for a missing name in ADR-006). | UB, PD (ADR-006) |
| FR-02 [MVP] | **Sign out** on this device. | PD |
| FR-03 [Store] | **Delete my account**, from inside the app and from a web page that works without the app. Deletes the user's personal data. If the user is the last ADMIN of a group, the longest-standing remaining member becomes ADMIN; a group with no members left is deleted. | GP (User Data policy, account deletion), PD (agreed in review) |

### Groups and members
| ID | Requirement | Source |
|---|---|---|
| FR-04 [MVP] | **Create a group** with a name. The creator becomes its ADMIN; the first ACTIVE list is created (LS-01). | UB |
| FR-05 [MVP] | **List my groups** with my role in each. | UB, PD |
| FR-06 [MVP] | **Create an invite** (ADMIN): a random code valid for 7 days, usable many times, shareable as text; a link once the backend has a domain (step 3a, ADR-007). **Revoke an invite** (ADMIN). | UB, PD (agreed in review; link: step 1d review) |
| FR-07 [MVP] | **Join a group** with an invite code. The user becomes a MEMBER. Joining a group one already belongs to changes nothing. | UB, PD |
| FR-08 [MVP] | **List members** of a group with their roles. | UB |
| FR-09 [MVP] | **Change a member's role** (ADMIN). BR-03 applies. | UB, PD |
| FR-10 [MVP] | **Remove a member** (ADMIN) or **leave a group** (any member). BR-03 applies. Items keep their author's name (BR-08). | PD |
| FR-11 [MVP] | **Group settings** (ADMIN): name, weekly closing day and time, time zone (BR-10). | UB, PD |

### Active list
| ID | Requirement | Source |
|---|---|---|
| FR-12 [MVP] | **View the active list**: items grouped by category, NEEDED before BOUGHT, each showing quantity, unit, note, who added it and, for BOUGHT, who bought it. | UB |
| FR-13 [MVP] | **Add an item**: name, quantity, unit, category (default `OTHER`), optional note. If a duplicate exists (BR-06), the app shows the existing item and offers to raise its quantity or add a separate item. | UB |
| FR-14 [MVP] | **Edit an item**: name, unit, category, note. The quantity is not part of the edit: it changes only by deltas (BR-09, ADR-008), so an edit never overwrites a concurrent "+". Who may edit what: BR-07. A concurrent edit is detected (BR-14). A BOUGHT item can be edited; its status does not change. A rename to the name of another NEEDED item is allowed (BR-06 applies to adding). | UB, PD (quantity: step 1e-2 review; BOUGHT and duplicate names: step 1e-3 review) |
| FR-15 [MVP] | **Mark an item bought**, or undo (IT-02, IT-03). | UB, PD |
| FR-16 [MVP] | **Delete an item**. Who may delete: BR-07. | PD |
| FR-17 [MVP] | **See changes by others** while the list screen is open, without a manual refresh (NFR-06). | UB |

### History
| ID | Requirement | Source |
|---|---|---|
| FR-18 [MVP] | **List archived weeks** of a group, newest first, and open one read-only with a filter: All, Not bought, Bought. Each week in the list shows how many items stayed not bought. | UB, PD (agreed in review) |
| FR-19 [MVP] | **Copy items from an archived week** into the active list: selected items, or all not-bought items of that week in one action. Each copied item goes through the duplicate rule (BR-06) automatically: a duplicate raises the quantity only when the unit matches, otherwise it is added separately. If raising would make the quantity more than 9999 (BR-05), the copied item is added separately instead. | UB, PD (agreed in review; above 9999: step 1g-3 review) |
| FR-20 [MVP] | **Weekly close**: when `closes_at` passes, the active list is archived and a new empty one starts (LS-02). Runs on the server, also when no one has the app open. | UB, agreed in review |

### Later (not in the MVP)
| ID | Requirement | Source |
|---|---|---|
| L-01 | Voice input: one phrase adds one item; later, a phrase like "two milk and bread" adds several. | UB |
| L-02 | Optional automatic translation of item names into the reader's language; the original is kept. | UB |
| L-03 | Fuzzy and cross-language duplicate detection ("молоко" / "молока" / "חלב" / "milk"). | UB, PD |
| L-04 | Push notifications ("Dad added 3 items", "the week was closed"). | PD |
| L-05 | Offline changes in the store (marking items bought without a connection), synced later. | PD |
| L-06 | Suggestions of frequent items. | PD |

---

## 4. Business rules

| ID | Rule | Source |
|---|---|---|
| BR-01 | Group access is checked in the database query by membership. A group, list or item of a group the caller does not belong to returns 404, the same as a missing one (no IDOR, no existence leak). | PD (ADR-007) |
| BR-02 | Operations marked ADMIN return 403 for a MEMBER. | UB, PD |
| BR-03 | A group always has at least one ADMIN. Demoting, removing or the leaving of the last ADMIN is rejected with 409, unless the leaver is the only member: then the group is deleted with its lists and invites. Account deletion follows FR-03 instead. | PD (step 1c review) |
| BR-04 | Item name: required, not blank, at most 100 characters after stripping (Java `strip()`), stored as typed apart from stripping. Note: optional, stripped like the name, empty after stripping means no note, at most 200 characters. No NUL characters. | PD (note stripping: step 1e-1 review) |
| BR-05 | Quantity: greater than 0, at most 9999, at most 2 decimal places. Units: `PCS`, `PACK`, `KG`, `G`, `L`, `ML`. Default: 1 `PCS`. | PD (agreed in review) |
| BR-06 | **Duplicate**: an item in the active list with status NEEDED whose normalized name (BR-13) equals the new one. Adding a duplicate without an explicit choice returns 409 with the existing item, so the client can offer: raise its quantity (only when the unit is the same) or add a separate item. A BOUGHT item is not a duplicate. The rule is checked when adding (FR-13, FR-19); an edit of the name (FR-14) and undo (IT-03) do not check it. | UB, PD (ADR-009; edit: step 1e-3 review) |
| BR-07 | Any member can mark any item bought or not bought and change any item's quantity. Name, unit, category and note can be changed, and the item deleted, only by its author or an ADMIN (403 otherwise). | PD (agreed in review) |
| BR-08 | Every item records who added it and who bought it. If that user leaves or is deleted, the item keeps the name shown at that time. | UB, PD |
| BR-09 | Quantity changes are deltas applied atomically on the server (`quantity = quantity + delta`); a concurrent change is never lost. | PD (ADR-008) |
| BR-10 | Each group has a weekly schedule: day of week, local time and IANA time zone. Default: Saturday 22:00 `Asia/Jerusalem`. `closes_at` of each list is the next such moment, computed with `java.time` so daylight saving changes are handled. A changed schedule applies from the next list: the ACTIVE list keeps its `closes_at` (ADR-007 Group settings). The time zone is an IANA id from `ZoneId.getAvailableZoneIds()`; fixed offsets such as `+02:00` are rejected (step 1g-4 review). | UB, PD (agreed in review, ADR-011) |
| BR-11 | Nothing is carried over at the weekly close. Not-bought items stay in the archived list, where FR-18 shows them and FR-19 copies them. | PD (agreed in review) |
| BR-12 | An ARCHIVED list and its items are read-only. Any change returns 409. | PD |
| BR-13 | Name normalization for duplicates: Unicode NFKC; strip and collapse whitespace by Java rules; lowercase with `Locale.ROOT`; remove Hebrew points (niqqud). Stored in a separate column. | PD (ADR-009) |
| BR-14 | Editing an item's name, unit, category or note (FR-14) sends the item `version`; a stale version returns 409. Marking bought and changing quantity do not need a version (BR-09, ADR-008). | PD (ADR-008) |
| BR-15 | Invite codes are random, at least 8 characters from an unambiguous alphabet, belong to one group, expire after 7 days, can be used many times and can be revoked by an ADMIN. | PD (agreed in review) |
| BR-16 | Group name: required, not blank, at most 50 characters after stripping (Java `strip()`), stored as typed apart from stripping. No NUL characters. | PD (step 1a plan review) |

---

## 5. Data model (draft, becomes Flyway V1)

- `users`: id, firebase_uid (unique), email, display_name, created_at.
- `groups`: id, name, close_day_of_week, close_local_time, time_zone, created_at, version.
- `memberships`: id, group_id, user_id, role (`ADMIN`/`MEMBER`), joined_at; unique (group_id, user_id).
- `invites`: id, group_id, code (unique), created_by, created_at, expires_at, revoked_at.
- `week_lists`: id, group_id, status (`ACTIVE`/`ARCHIVED`), started_at, closes_at, closed_at, revision; at most one ACTIVE per group (partial unique index).
- `items`: id, list_id, name, name_normalized, quantity numeric(6,2), unit, category, note, status, added_by, added_by_name, created_at, bought_by, bought_by_name, bought_at, updated_at, version.

Categories (fixed in the MVP): `PRODUCE`, `DAIRY_EGGS`, `MEAT_FISH`, `BAKERY`, `DRY_GOODS`,
`FROZEN`, `DRINKS`, `HOUSEHOLD`, `HYGIENE`, `OTHER`.

---

## 6. UI flows (Android)

1. **Sign in** with Google (FR-01).
2. **My groups**: list, "Create group", "Join with code" (FR-04, FR-05, FR-07).
3. **Active list** of a group: items by category, add bar at the bottom, tap to mark bought,
   "+" / "−" for quantity, duplicate dialog (FR-12..FR-17).
4. **History**: archived weeks with the not-bought count, open one with the filter, "Copy not
   bought to this week", "Copy selected" (FR-18, FR-19).
5. **Group**: members, invites, settings for ADMIN, leave group (FR-06, FR-08..FR-11).
6. **Settings**: app language (Hebrew, Russian, English), sign out (FR-02); delete account in the Google Play phase (FR-03).

---

## 7. Non-functional requirements

| ID | Requirement | Source |
|---|---|---|
| NFR-01 | The backend is an OAuth2 resource server and accepts only Firebase ID tokens (RS256, Google JWKS, issuer and audience of our Firebase project). It issues no tokens of its own and stores no passwords. | PD (ADR-006) |
| NFR-02 | Tokens and personal data are never written to logs. | PD |
| NFR-03 | Every error response is RFC 9457 Problem Details. | PD (ADR-005) |
| NFR-04 | All validation happens on the server; client checks are only for convenience and are never stricter than the server. | PD |
| NFR-05 | Order: groups by name; items by category order, then NEEDED before BOUGHT, then `created_at`, then id; archived lists by `closes_at` descending, then id descending. | PD |
| NFR-06 | While the list screen is visible, the client refreshes every 5 seconds with a conditional GET (ETag / `If-None-Match`, 304 when nothing changed). No requests while the app is in the background. | PD (ADR-010) |
| NFR-07 | UI in Hebrew, Russian and English, chosen in the app; full RTL layout for Hebrew. Item text is shown as typed, with bidirectional isolation. | UB, PD (ADR-013) |
| NFR-08 | The API is documented with OpenAPI (springdoc); each operation lists its 4xx responses. | PD |
| NFR-09 [Store] | A privacy policy is published and linked in the app and in Play Console. | GP |
| NFR-10 | Development and manual checks run on real Android devices; no emulator is required. | PD (agreed in review) |

---

## 8. Out of scope for the MVP

- Everything in the "Later" table (voice, translation, fuzzy duplicates, push, offline writes, suggestions).
- iPhone and a web client (except the account deletion page, FR-03).
- Prices, budgets, receipts, photos, barcodes, store aisle mapping.
- Several lists per group at the same time.
- User-defined categories.
- Sign-in methods other than Google.
- Pagination (lists are small; history is paged later if needed).

---

## 9. Open questions

| ID | Question | Status |
|---|---|---|
| OQ-01 | Name of the app and the Android application id. | Resolved: "Reshima", application id `io.github.shtaigen.shoppinglist` (see Purpose). |
| OQ-02 | Who may edit and delete items? | Resolved: BR-07. |
| OQ-03 | What happens to not-bought items at the weekly close? | Resolved: nothing is carried over; history shows them with a filter and copies them in one action (BR-11, FR-18, FR-19). |
| OQ-04 | Account deletion when the user is the last ADMIN. | Resolved: FR-03. |
| OQ-05 | Invite lifetime and reuse. | Resolved: BR-15. |
| OQ-06 | Default closing day and time. | Resolved: Saturday 22:00 `Asia/Jerusalem`, changeable per group (BR-10). |
| OQ-07 | Fixed categories or user-defined? | Resolved: fixed in the MVP (section 5). |
| OQ-08 | Fractional quantities. | Resolved: BR-05. |
| OQ-09 | Backend hosting. | Partly resolved: a paid plan is acceptable. The provider and region are chosen before the deployment step (ADR-015). |
| OQ-10 | Publishing. | Resolved: home version first, Google Play later and only if decided (ADR-018). For Google Play: a full production release. A new personal developer account needs a closed test with at least 12 testers opted in for 14 continuous days before production access, so the closed test starts as soon as the Android MVP is usable, and 12 testers are recruited in advance (ADR-017). |
