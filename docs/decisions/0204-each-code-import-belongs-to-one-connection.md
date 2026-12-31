# ADR 0204: Each code import belongs to one connection

**Status:** Proposed
**Date:** 2026-12-30
**Authors:** Hephaestus maintainers

**Supersedes:** [ADR 0194](0194-a-workspace-has-one-source-control-tool-at-a-time.md)

## Context

A team can use GitHub and GitLab together. Two GitLab groups can also give access to the same project.
The workspace, host and repository number then identify the project but cannot tell us which account allowed a read.
The team needs one workspace and a way to remove one account without losing work from the other.

## Considered options

1. Keep one code source in each workspace. The team must manage membership twice and split its practice history.
2. Allow one account per tool. Two installations on GitHub still require separate workspaces.
3. Store the connection for each import. We must carry it through each read, write and retry. This lets two accounts share a repository mirror and keep their own access rules.

### Already priced and declined

[ADR 0194](0194-a-workspace-has-one-source-control-tool-at-a-time.md#considered-options) declined several tools because repository monitors and callers had no way to name the connection.
The migration now gives each monitor an owner or removes it if the owner is uncertain.

## Decision

1. A workspace can connect several GitHub installations and GitLab groups. An admin chooses for each one whether its people can join, and a new one starts with this off. One designated connection also sets roles. Adding a code source cannot change that designation. A membership holds while one connection that lists the person, or an invitation link, holds it.
2. A monitor belongs to one connection. Use that connection for sync, webhook handling, evidence, feedback and retries. Check workspace, current access and the target before use. If the caller cannot distinguish between imports, refuse the operation. When several active connections reach one repository, one of them reviews and writes there: the one that an admin chose, or else the one that was made first. A review that started keeps its connection.
3. Check reader access before counting work. Count work that two connections import once. A link can reveal a related item only if the reader can also see that item.
4. Removing one source removes its imports. Keep a shared mirror while another source needs it. Keep historical activity with no proven owner out of the view. Include it in personal export and erasure.

## Consequences

The team can work in one workspace. An administrator may have to select repositories again after the upgrade.
A reader sees a project once, also if two connections import it. Each selection has its own sync state.
See [Sync and erasure](../contributor/sync-lifecycle.mdx) for the storage rules.

## Confirmation

`SourceControlConnectionUniquenessDatabaseTest` checks that different accounts can stay active together.
`SharedRepositoryRemovalIntegrationTest` checks ambiguous imports, withdrawal and erasure.
`MemberConnectionsIntegrationTest` checks what each connection and an invitation link hold, and what a switch-off or a disconnect ends.
`SharedRepositoryIntegrationTest` checks which connection reviews a shared repository.
`WorkItemControllerIntegrationTest` checks that work of two connections counts once, and only while one of them admits the reader.

## Revisit trigger

Revisit the role rule if a team needs a second connection to set roles.

## Sources

- [GitHub installation tokens](https://docs.github.com/en/apps/creating-github-apps/authenticating-with-a-github-app/generating-an-installation-access-token-for-a-github-app) explain how to identify the installation that can issue a token.
- [GitLab group access tokens](https://docs.gitlab.com/user/group/settings/group_access_tokens/) explain why a group and its subgroup can both reach a project.
