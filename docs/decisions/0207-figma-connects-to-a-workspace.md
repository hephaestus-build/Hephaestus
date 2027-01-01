# ADR 0207: Figma connects to a workspace

**Status:** Accepted
**Date:** 2027-01-01
**Authors:** Hephaestus maintainers
**Supersedes:** [ADR 0185](0185-hephaestus-reads-a-figma-version-with-the-members-own-grant-at-the-members-request.md), [ADR 0186](0186-figma-signs-in-and-a-linked-members-consent-also-grants-the-read.md)

## Context

A design is work, like a pull request. A pull request can link to the frame that explains the change.
A copy that a member sends from a plugin cannot tell a reviewer what that frame shows now.
An OAuth app can read files that the person who authorized it can open. This tells us nothing about another member's access.

## Decision drivers

- Keep a link to a frame useful in Work and in a review.
- Let the admin choose the audience before the first file appears.
- Keep sign-in, permission to read a file and an explicit submission separate.

## Considered options

1. **Read only at a member's request.** This limits access to that member. A shared review cannot follow a link to the design.
2. **Connect selected files and specify the audience.** The workspace can review a shared design. The admin must decide when it is safe to share a whole file.

## Decision

Use the same five parts of an integration as for the other tools. This replaces the submission-only rule, the ban on a connection and the comment restriction in ADR 0185.

1. **Connect.** An admin authorizes the workspace app and selects a file or the files directly in a folder. A check reads the selection without adding it.
2. **Read.** Work keeps the file identity, title, version and attribution. Open a part at its native revision and retain the evidence that the review used. Preserve a missing part as a gap.
3. **Access.** The default selection shares the file with the workspace. A restricted file needs a member grant and a separate confirmation for that file. Confirmation expires after 15 minutes. A live check can remove access. Shared reviews cannot read restricted files.
4. **Listen.** Verify the webhook passcode and subscription. Reconcile missed changes with the selected files.
5. **Act.** When the admin permits comments, Hephaestus can comment at a frame, reply or react on shared files. A correction is a reply to the original comment.

Keep the identity rules of ADR 0186. Only a login provider signs a person in. Use the Figma user ID for identity, require explicit linking and keep account creation under operator control.

Replace the combined consent in rules 2 and 5. Signing in or linking an account grants no workspace or file access.
A member authorizes the workspace app separately to confirm access to restricted files. Unlinking removes the member's grants.

The FigJam plugin still sends the selected work only when the member asks.
Keep that copy until the sender deletes it or the history period ends.
Disconnecting a workspace stops reads and writes through that connection. The [admin guide](../admin/configuration-readiness.mdx#connect-figma-to-a-workspace) gives the steps.

## Consequences

- A review can open a frame at the version it cites. A later change cannot silently replace its evidence.
- A shared selection gives members access in Hephaestus even if they cannot open the original in Figma. A frame link selects the whole file.
- Restricted access costs a separate authorization and repeated checks. A provider limit can leave part of the design unavailable.

## Confirmation

- `FigmaCourseIntegrationTest` verifies connection, frame image, comment, objection, correction and restricted access.
- `FigmaFileIntegrationTest` separates two members and excludes restricted files from shared reviews.
- `FigmaSubscriptionsTest` checks subscription ownership and removal.
- `FigmaCourseTest` refuses a deleted frame and checks that a reply stays in the original thread.

## Revisit trigger

Revisit the access decision if Figma adds a grant that identifies both the approved files and the people allowed to read them.

## Sources

- [Figma OAuth apps](https://developers.figma.com/docs/rest-api/oauth-apps/) explains whose authority the app uses. This requires an explicit audience.
- [File endpoints](https://developers.figma.com/docs/rest-api/file-endpoints/) allow a specific version and node IDs, so the review can open the linked frame on demand.
- [Comment endpoints](https://developers.figma.com/docs/rest-api/comments-endpoints/) support replies and provide no edit operation. This determines how to correct feedback.

## Already priced and declined

- [Plugin capture alone](0185-hephaestus-reads-a-figma-version-with-the-members-own-grant-at-the-members-request.md#considered-options) requires a new submission to see a change.
- [A shared Figma account](0185-hephaestus-reads-a-figma-version-with-the-members-own-grant-at-the-members-request.md#considered-options) loses individual accountability.
- [Personal or plan tokens](0185-hephaestus-reads-a-figma-version-with-the-members-own-grant-at-the-members-request.md#considered-options) do not prove a member's access.
- [Link-only Figma identities](0186-figma-signs-in-and-a-linked-members-consent-also-grants-the-read.md#considered-options) require another sign-in at pairing.
- [Sign-in only at pairing](0186-figma-signs-in-and-a-linked-members-consent-also-grants-the-read.md#considered-options) gives the same identity different rights on different pages.
- [A sign-in broker](0186-figma-signs-in-and-a-linked-members-consent-also-grants-the-read.md#considered-options) adds another holder of the credential.
- [Trusting the plugin's user ID](0186-figma-signs-in-and-a-linked-members-consent-also-grants-the-read.md#considered-options) lets a client choose a person's identity.
- [Keeping an unlinked consent](0186-figma-signs-in-and-a-linked-members-consent-also-grants-the-read.md#considered-options) risks binding it to the next person who signs in.
