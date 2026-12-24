# ADR 0170: Hephaestus and browser assistants can fill in the person's page, and only the person presses a control that saves

**Status:** Proposed
**Date:** 2026-11-30
**Authors:** Felix T.J. Dietrich

**Builds on:** [ADR 0083](0083-each-purpose-uses-one-governed-model-and-every-call-is-counted.md) decision 10 (the AI choice is a ceiling), [ADR 0154](0154-a-conversation-stores-no-output-of-a-context-tool.md) (no stored tool output), [ADR 0163](0163-the-mentor-builds-a-context-packet-from-current-source-refs.md) (the context packet)

**Relates to:** [ADR 0148](0148-actions-need-an-approval-bound-to-a-digest-and-1-0-reserves-only-their-names.md) (actions on a person's behalf), [ADR 0110](0110-a-workspace-admins-mcp-client-configures-practices-through-the-workspace-mcp-endpoint.md) and [ADR 0136](0136-a-persons-own-assistants-get-a-member-mcp-endpoint-in-1-x.md) (the MCP endpoints for clients outside the browser)

> **Scope by release.**
>
> - Everything here ships dark behind the `PAGE_TOOLS` feature flag. Nothing adds a server write path.
> - The page side comes first: the page tools, the marks, **Attach this page** and the browser setting.
> - The model side follows, planned for 2026-12-19: a Hephaestus turn that reads the page through the page tools and returns a page proposal.
> - The flag turns on in 1.x, after the model side passes its stories and route tests.

## Context

The webapp moves its primitives to UI SDK (ADR 0171, proposed).
UI SDK has an agent bridge: `createAgent` returns `snapshot`, `query` and `act` for the components on the page.
`registerTools` gives the same three tools to the assistant built into the browser, through WebMCP (`document.modelContext`).
With them, Hephaestus, or the person's own browser assistant, could read the page and fill in its controls when the person asks.

The bridge has three properties that set the constraints:

1. It is permissive by default. Without an `allow` callback, it runs every supported action, also a `press` on a button whose effect cannot be undone.
2. `act` calls the component API directly. Key and pointer handlers do not run, but change callbacks do.
3. A snapshot holds text that people wrote: work titles, feedback, discussion and names. That text can carry instructions to a model.

A browser assistant already reaches the page without WebMCP. It reads the DOM and clicks pixels, and it sees none of our labels or marks.

The real constraint is that the page tools add no authority.
A person must get no effect from Hephaestus or from a browser assistant that the person did not see and press.

## Decision drivers

- Every write keeps the person's own rights, and the server checks them as it does for a click.
- Text on the page can change at most a proposal that the person sees in place.
- A snapshot is personal data. The person's AI choice governs what Hephaestus sends to a model, and the person's grant governs what a browser assistant gets.
- A workspace never sees another. A page tool reads only the workspace of the page.
- Every change that a page tool makes can be undone.
- One component layer and one tool set: no second confirmation surface beside the real controls, and no second tool set for the second caller.

## Considered options

1. **No page tools.** Hephaestus tells the person in words which control to use. A browser assistant still operates the page by pixels, with no marks and no `allow`.
2. **The bridge with no `allow`.** It can press any button, also Delete. Text on the page can then cause an effect.
3. **An `allow` that asks the person in a Hephaestus prompt.** This is the "Ask first" pattern of UI SDK. The prompt is a second confirmation surface. It shows the arguments that the model chose, without the context of the real dialog. People learn to answer yes.
4. **The server runs the proposal through the API.** This is an action under ADR 0148. It needs an approval bound to a digest, and the person does not see the change on the page.
5. **WebMCP only through the member MCP endpoint of ADR 0136.** That endpoint serves clients outside the browser with their own token. A browser assistant has no token. It acts in the person's session, so a token audience, scopes and a grant row have nothing to bind.
6. **One page tool set for Hephaestus and browser assistants, an allow list of changes, a grant for each browser, and the person presses every control that saves (chosen).**

## Decision

Option 6.

1. **One bridge, with an explicit allow list.**
   - Only `webapp/src/lib/page-tools/` imports `@ui-sdk/*/agent`. It calls `createAgent` once, with `allow`, and loads only when a caller needs it.
   - `allow` permits only these actions: `setValue`, `setChecked`, `setPressed`, `clear`, `setOpen`, `open`, `close` and `toggle`.
   - `allow` refuses `press`, every other action, and every step that has `confirm`. No code answers a `confirm` for the person.
   - Why no `press`: a press can start an effect that has no reverse. If a mark is missing, text on the page could then cause that effect. A staged value causes nothing until the person presses.
   - Hephaestus and a browser assistant reach the page through the same rules.
   - A page tool reads only what is on the page now. UI SDK remembers the last state of a field that left the page until the document reloads, also after a switch of the workspace. `toolsOnPage` removes it from the results of `snapshot`, `query` and `act`. A closed tab or section of the current page is part of the page: `query({ closed: true })` reads its controls. It leaves out a part there that has no action and is not disabled, such as a progress bar, because UI SDK lists that part like one that left.
2. **Authorization stays on the server.**
   - Every write goes through the generated client to a workspace-scoped endpoint, with the person's session. The server checks the role on each call, as for a click.
   - That server check is the only write path. The page tools add no endpoint, no token and no grant row. So the token audience, scopes and audit grant of ADR 0110 and ADR 0136 have nothing to bind.
   - No permission check and no validation is only in a key or pointer handler. Put it in the change callback or on the server.
   - These break the rule:
     - a check that only a key or pointer handler makes
     - an endpoint that takes a client value, such as "confirmed", as authority
     - a server path that runs a proposal
     - an `allow` that returns `true` without a read of `step.confirm`.
3. **Every consequential control has `data-agent-confirm`.**
   - A consequential control is a control whose press, committed change or opening writes to the server or sends a message. An example of the last kind is the conversation drawer of the header: opening it marks the conversation read, and nothing can undo that read. It carries `data-agent-confirm` on its trigger, the **Ask Hephaestus** button, so the page tools never open it. While the drawer is closed, its content is not on the page, so the bridge checks only the trigger.
   - The mark is one sentence in the product voice that says what the control does.
   - It goes on the control itself. A mark covers all that its element holds, so a mark on a dialog also stops the page tools at the fields in the dialog.
   - The pull request that adds or changes the write of a control adds its mark.
   - Decision 1 refuses every `press`, so a missing mark matters only on a control that saves on a change, such as a switch. A step can reach such a control behind a closed tab or section, because `act` opens what a control is behind. The sweep in § Confirmation therefore runs on every entry of `query({ closed: true })`, not only on the entries of `snapshot()`.
   - No tab or section saves when it opens. `query` opens tabs and sections to read them, and puts them back.
4. **Marks keep content and grants from the page tools.**
   - `data-agent-hidden` goes on content that another person wrote or that is about another person: their work, feedback, observations, messages and names.
   - `data-agent-hidden` also goes on every control that has no reverse operation (decision 8), and on every control that changes a grant, a consent or the AI choice: **Browser assistant**, the AI choice and research participation. Why: a change of a grant or a consent that a page tool made is a bad record, even when it can be reversed.
   - `data-agent-secret` goes on every token, key, webhook secret and recovery code.
   - The pull request that shows such content or such a control adds its mark.
5. **Page text never causes an effect.**
   - A page snapshot enters the context packet of ADR 0163 as escaped string values, with the role of untrusted page content.
   - The answer carries a page proposal as a typed part, never as prose. A page proposal is a list of values, each `{ ref, key, value }`, that cite snapshot refs. The server refuses a value whose ref is not in the snapshot.
   - The browser applies a proposal only on the page and in the workspace where its snapshot was taken. If the person has moved on, the proposal shows a link back instead of staged values.
   - The browser applies the values with `stageChanges`, through `allow`. `stageChanges` runs only `set<Key>` actions, so a proposal can change a value or an open state, such as a tab or a section, which decision 1 allows. It cannot press. Each staged value shows at its control.
   - The proposal then points at the consequential control and shows its mark. The person presses that real control, or does not.
   - The proposal has **Revert** and no confirm button of its own.
   - A browser assistant gets the same result: values it may change, and the sentence of each control that only the person presses.
6. **Hephaestus reads the page only when the person attaches it.**
   - The composer has **Attach this page** only on a page that `ATTACHABLE_PAGES` in `src/lib/page-tools/attachable-pages.ts` declares as attachable. A page is attachable when it shows only the reader's own content and controls, or when every part about another person carries `data-agent-hidden`. The default is not attachable. Why: a missing hidden mark then cannot send another person's work to the reader's model.
   - The browser takes a snapshot only for a question that carries the page. It never takes one in the background.
   - The question shows that it carried the page.
   - A snapshot entry holds more than a value: its label, nearby row text, title and description text, item labels, button text and the names of its sections. All of it is text that the page shows.
   - In that turn, Hephaestus calls `snapshot` and `query`, the same page tools as a browser assistant (decision 7). The browser runs each call with the person's session, and the server declares the tools without running them. Hephaestus gets no `act`: it returns a page proposal (decision 5). It gets no `open_page`: an answer links to a page, and the person follows the link.
   - Each call shows in the conversation as a tool call, with what it read. A page proposal shows its staged values, **Revert**, and the control that the person presses.
   - The turn uses a model only within the person's AI choice (ADR 0083 decision 10). No AI offers no **Attach this page**. In-house sends the snapshot only to an In-house model.
   - On an attachable page, decision 4 keeps other people's content out, so only the reader's choice applies. This keeps the rule of ADR 0110 that each subject's AI choice applies to what reaches a model.
   - The server stores no snapshot and no result of `snapshot` or `query`. The stored turn holds a note in their place, as ADR 0154 decides for the output of a context tool. No new store is added.
7. **A browser assistant gets the page tools only by the person's grant for that browser.**
   - The setting **Browser assistant** turns the grant on for the current browser. It is off by default, and stored in that browser only.
   - The browser is the host. A grant in one browser reaches no other browser, and turning it off unregisters the tools at once, also in the other tabs.
   - No AI hides the setting and registers nothing.
   - Why WebMCP at all: a browser assistant reaches the page without it, through the DOM and by pixels, and then no mark and no `allow` applies. Through WebMCP it reads our labels, and our marks and `allow` apply. The tools add structure, not reach.
   - `registerBrowserTools` registers `snapshot`, `query` and `act` (decisions 1 to 5), and one Hephaestus tool, `open_page`. It does not use `registerTools` of UI SDK, because that gives out what left the page (decision 1).
   - A browser assistant gets the page tools on every page, also on a page that is not attachable. The hidden marks still apply, but no sweep checks them there. Why: the assistant can read that page from the DOM anyway, and its own model is the person's choice.
   - The AI choice In-house does not limit a browser assistant, because the person chose that assistant and its model. Only No AI registers nothing.
   - `open_page` opens a page from the command list of the app, such as a practice, a review or a setting. It takes only commands that navigate, never an action. Its ids and labels are the fixed ones of the command list, never text from data such as a practice name.
   - `open_page` opens no page on the list of pages whose load writes. Today that list holds the practice page and the conversation page: a load of the practice page records the first read of its feedback, and an open conversation marks the conversation read. The conversation drawer in the header is the same read on every page, so decision 3 marks it. For those, the assistant gives the person a link. Why: a load by an assistant would record a read that the person never made, and the unread count and the reminders would stop. ADR 0136 decision 5 says that a host changes no record.
   - A Hephaestus tool reads no data that the page does not show. Why: a tool that read feedback from the API would send it to a destination that the delivery rules do not know.
   - A Hephaestus tool takes no workspace argument. `open_page` opens only pages of the workspace of the current page, or the person's own settings. A switch of the workspace registers the tools again with the new list.
   - Every Hephaestus tool sets `untrustedContentHint`.
   - Tool names and result sizes follow the [conventions for MCP and WebMCP tools](/contributor/mcp-tools#conventions-for-mcp-and-webmcp-tools).
   - In a browser without `document.modelContext`, nothing registers.
   - One command list in `src/lib/commands/` names every page and action that a person can open: the ⌘K palette, the keyboard shortcuts, the "?" sheet, `aria-keyshortcuts` and `open_page` read it. It also declares which pages load with a write. `src/lib/page-tools/attachable-pages.ts` declares which pages are attachable (decision 6), so the Hephaestus panel reads that list without the code of the whole command list. Why: each fact then has one home, and a page that the palette reaches is a page that a browser assistant can find.
   - The Hephaestus browser extension registers no tools on GitHub, GitLab or Figma pages. Why: a tool registers in the page's own scripts, so that site's scripts could call it and read the person's feedback.
8. **Every change can be undone.**
   - A change that a page tool makes is a value or an open state on the page, and the page records it with `createHistory` with the keys `value`, `checked`, `pressed` and `open`. So **Revert** also closes a section that a proposal opened. Hephaestus's staged values and a browser assistant's values both have the source `agent`, so one **Revert** covers both.
   - **Revert** puts back only what the page tools changed since the last save, and keeps the person's own changes. When a save that the person started succeeds, the page calls `history.clear()` for the whole page. A staged value in another form on that page then stays on the page without **Revert**, and it is still not saved. A failed or cancelled save keeps the history, so **Revert** stays. A save through a keyboard shortcut counts like a press. Why: `undoSource("agent")` reverts every `agent` entry in the history. Without the clear, **Revert** would put back a value that the person already saved, and the next save would write the old value again.
   - **Revert** calls `history.undoSource("agent")`. It puts back the values from before the page tools changed them, and keeps the person's own later changes. Why not `staged.revert()`: it also overwrites a control that the person edited after the proposal.
   - **Revert** goes away when that save succeeds. After it, the undo is the reverse operation on the server.
   - A write happens only when the person presses. Its undo is the reverse operation on the server, such as **Restore** for **Withdraw**. The one undo helper on `createUndoStack` records it.
   - A control without a reverse operation is hidden from the page tools (decision 4). A proposal never points at it.
9. **Vocabulary.**
   - User-facing text says "Hephaestus can fill in this page when you ask. You press the button that saves it."
   - It never calls Hephaestus an agent. The code keeps the `agent` names of UI SDK.
   - [Practice feedback language](../contributor/practice-feedback-language.mdx#mentoring-planned) owns **Page proposal**, **Attach this page** and **Browser assistant**.
   - The [review glossary](../contributor/practice-review-glossary.mdx#mentoring-terms-planned) owns **Page tools**, **Page snapshot** and **Consequential control**.

### What this changes in other ADRs

No ADR changes now.
ADR 0136 stays the path for assistants outside the browser. It holds a token, so it needs the audience, grants and audit of ADR 0136.
The 1.x change that builds the model side amends ADR 0163 with the section and the cap of the page snapshot.
A page proposal is not an action of ADR 0148: it writes nothing, and the person makes each write with a press.

## Consequences

- Good: the page tools add no authority. Each write uses the same endpoint and the same rights as a click.
- Good: injected text can at most change a staged value that the person sees and can revert.
- Good: a browser assistant reads labeled controls, our marks and our `allow`, not pixels.
- Good: the command list feeds the palette, the shortcuts and `open_page`, so a page that the palette reaches is a page that a browser assistant can find.
- Bad: every consequential control needs a mark. A mark that is not there is a client-side miss, and the server cannot detect it.
- Bad: Hephaestus reads less on admin and team pages, because other people's content is hidden, and a page is not attachable until it is declared.
- Bad: a browser assistant cannot open the practice page, the conversation page or the conversation drawer itself. It gives the person a link.
- Bad: `act` returns `values` only for refs in the snapshot. The snapshot lists at most 100 components. On a longer page, `values` can omit a field that `act` just set.
- Bad: the `more` entry of `snapshot` and `query` still counts fields that left the page. UI SDK counts before the page tools remove those fields. The count reveals a number only, never a value.
- Bad: UI SDK and WebMCP are both in draft. The bridge semantics and `document.modelContext` can change in a version bump.
- Bad: the bridge has no `destroy`. After the grant ends, the tools are unregistered, but the bridge stays until the page reloads. It sends nothing without a question or a call.
- Bad: the grant lives in the browser. A person who uses two browsers turns it on twice.

## Confirmation

Partly enforced. The page side for browser assistants has the lint rules and the tests of the first list below, except three. The sweep over attachable pages, the composer test and the proposal stories come with **Attach this page** and the model side.
The flag `PAGE_TOOLS` stays off until the page side has these checks and the existing controls that save on a change carry their marks.
Examples are research participation, the weekly digest, product feedback sharing, practice feedback, login providers, the passkey policy and the conversation drawer of the header.

The pull request that adds the page side adds these checks:

- `no-restricted-imports` refuses `@ui-sdk/*/agent` outside `src/lib/page-tools/`. In `extension/`, a rule refuses `@ui-sdk/*/agent` and `modelContext`.
- A unit test of `allow` fails when it permits `press`, a step with `confirm`, or an action outside the list.
- A unit test fails when a tool registers without the grant or under No AI, when turning the grant off in another tab leaves a tool registered, or when a tool takes a workspace argument.
- A unit test fails when the `open_page` list holds an action, a page of another workspace, a page on the list of pages whose load writes, or a label from data, or when a workspace switch leaves the old list registered.
- A unit test fails when a Hephaestus tool sends a request.
- A unit test and a route test fail when a result of `snapshot`, `query` or `act` holds a field that left the page. The route test switches the workspace first.
- A route test sweep fails when an allowed action on a route causes a request other than `GET`. It runs the production `allow` on every entry of `query({ closed: true })`, so it also reaches the controls behind closed tabs and sections. It finds a consequential control without a mark. Its fixtures put each known write in the state that triggers it, such as an unread answer for the conversation drawer, so that a write that happens only in that state is seen. `query` walks at most 24 closed places without a report (`reach` in `dist/page/agent/agent.js` of `@ui-sdk/core` 0.1.0-beta.18), and cuts its result at 100 entries. The sweep therefore counts the tabs and sections of the page itself, and fails when `query` reached fewer of them or cut its result. It waits until no part of the page waits for its code, and it fails when it does not reach a control that its route table names in `mustReach`.
- A route test sweep over every attachable page seeds another person with distinctive fixture text and a fixture secret. It fails when that text or the secret appears anywhere in the serialized result of `snapshot` or `query({ closed: true })`, which includes `value`, `query`, `error` and `errors`.
- A route test fails when an open through `open_page` sends a request that a click on the same link does not send.
- A route test fails when the composer takes a snapshot without a question that carries the page.
- Stories with play functions cover the proposal, the press on the real control, the refusal and **Revert**. One play function accepts a proposal, saves, takes a second proposal and presses **Revert**: the saved value stays. Another one fails the save and checks that **Revert** is still there.

Two rules have no automatic check. The review of the pull request that touches them checks them:

- decision 4's hidden mark on a control without a reverse operation;
- decision 7's list of pages whose load writes: today, the practice page and the conversation. The pull request that adds a write to the load of a page adds that page to the list.

The pull request that adds the model side adds these checks:

- A server test fails when a stored turn holds a result of `snapshot` or `query`, or the attached snapshot, instead of its note.
- A server test fails when a page proposal holds a ref that is not in the snapshot of its question.

## Revisit trigger

- A UI SDK release changes `allow`, `registerTools`, `data-agent-confirm` or `data-agent-hidden`.
- The WebMCP draft changes `registerTool` or its hints, or a browser asks the person before a tool call.
- Chrome lets an extension register tools that the page cannot call.
- People ask more than once a month that Hephaestus presses a control that saves.
- A consequential control without a mark reaches `main`.

## Sources

- UI SDK, [Agents: Permissions, History and Undo, and WebMCP](https://cdn.jsdelivr.net/npm/@ui-sdk/react@0.1.0-beta.17/docs/agents.md), the docs of the pinned version.
  - `act` skips key and pointer handlers.
  - "An `allow` that returns `true` without reading `step.confirm` answers yes for the person."
  - `registerTools` "asks for an `allow` of its own", and does nothing without `document.modelContext.registerTool`.

  These give decisions 1 to 3, 7 and 8.
- W3C Web Machine Learning Community Group, [WebMCP](https://webmachinelearning.github.io/webmcp/), draft report. Tools run in the page with its session. This gives decision 7.
- OWASP, [LLM01:2025 Prompt Injection](https://genai.owasp.org/llmrisk/llm01-prompt-injection/). "Segregate and identify external content", and "Require human approval for high-risk actions". This gives decision 5.

## Update — 2026-12-09: the weekly digest is retired

The weekly digest section is gone from the settings page, so it is no longer an example of a page that fills in a section. The rules of this decision stand.
