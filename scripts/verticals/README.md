# Move server packages

Use a clean worktree. Run `vp install --frozen-lockfile` at the repository root.
For a move or a rebase, install Maven 3.9 and set `JAVA_HOME` to JDK 25.
Check the JVM with `mvn -version`. Maven downloads the pinned OpenRewrite plugin on first use.

## Check the input

Run `vp run move:plan pilot`. To inspect a commit without checking it out, append its revision.
Use `pilot` for accounts and operations together, `all` for all owners, or a single package name from
[mapping.json](mapping.json). The same scopes apply to the move and the proof.

Read the files under `.context/verticals/<scope>/`. Each run replaces these reports.

| File               | Contents                                                                                                                               |
| ------------------ | -------------------------------------------------------------------------------------------------------------------------------------- |
| `paths.tsv`        | One row per application file in the input commit. Columns are `source`, `destination` and `owner`. Paths start at the repository root. |
| `rewrite.yml`      | The generated recipe for this scope and input tree.                                                                                    |
| `inventory.txt`    | Source locations that use names outside Java references, including possible persisted names.                                           |
| `publications.tsv` | Each changed event type and listener ID, with its old and new names.                                                                   |
| `publications.xml` | Preview of the Liquibase change set and rollback. The file exists only if a publication name changes.                                  |
| `blocked.txt`      | Names that need a decision before the move. A nonempty file stops the command.                                                         |

The mapping assigns paths under the production and test Java roots, the resource roots and the application directory.
The most specific literal prefix wins. An exact filename takes precedence over a wildcard.
A wildcard matches within one path segment. Test rules take precedence over production rules.
An unknown path, a tie or a destination collision stops the plan.
The `targets` entries give each owner's package and intended dependencies.
For a split named interface, the plan checks which types each production module uses.
Review changes to the interface and its consumers in the proof.
When a closed module moves under Mentor, Delivery or Work, the plan maps its existing grants
to the [named interfaces](nested.ts) of the new owner. A root and its SPI keep separate grants.
For example, `conversation` becomes `mentor::conversation` and `conversation::spi` becomes `mentor::conversation-spi`.
The plan removes grants that now point to the caller's own module.
Only the two evidence grants can follow a caller into Mentor.
For each grant, the caller must use the contract and its original module must declare the dependency.
Shared code and resources keep their paths.

## Resolve names before the move

Review the inventory on the **old** tree. It includes consumers outside the selected owners.

- Before you rename an event type or listener ID, commit a [migration fragment](../../.migration/README.md)
  on the move branch. Start its heading with `#### 🔴 Stop every role` and name `event_publication` in the body.
  An old server can write obsolete names after the migration runs. One fragment covers every move in the release.
  The plan, move and proof check the input commit. A feature rebase can still replay earlier commits.
- Review the pairs in `publications.tsv`. The move adds one changelog under `db/changelog/next/` if a publication name changes.
  It updates exact event types and whole class names in listener IDs, including parameter types and nested classes.
  It preserves explicit IDs. The update covers completed rows too. The rollback reverses the mapping.
  The proof checks the generated file against the original sources. It names each affected plain after-commit listener
  that the registry trigger in `application.yml` excludes. An ambiguous trigger or a missing pair stops the move.
  The registry stores the runtime class. The check stops unless it can identify the exact listener parameter
  as a record or final class. It checks each overload and the enclosing types of nested events.
  An inherited listener can run under a different declaring class. For listeners in the registry,
  the move stops if it changes the event, the declaring type or a subtype and the listener belongs
  to an abstract class, an interface or a class with a subtype in the application sources.
- Check Jackson type IDs, job classes and lock names, JSON writers, `jsonb` columns and literal class names in changelogs.
  Jackson can store a class name even when the class literal is inside a nested call such as `Map.of(...)`.
  Keep stored values readable. Never edit a released migration to change a reference.
- Check class-derived metrics, logger keys in application and Helm YAML, Spring scans, AOT and reflection hints,
  ArchUnit patterns, Modulith dependencies, query literals and GitHub source links in the docs.
  The architecture checks also follow relative class names in Spring test assignments and sets,
  and relative method names in the after-commit repair inventory.
  Only the declaring type moves. Nested class names, method names and context keys stay fixed.
  A split package can have more than one destination. Resolve its consumers before retrying.
- The move updates qualified Java types in Javadoc `{@link}` and `{@linkplain}` targets, including in
  `package-info.java`. It keeps labels and member names. The proof rejects a link to a type at its old path.
- Read each `bare package name`. An architecture test can join such a name to the base package.
  The plan cannot rewrite it. Update the list in the commit of the move.
- Read each `package pattern (… gained, … lost)`. The package receives or loses classes in the move.
  Decide whether the rule or the exemption must cover the new set.
- Read each `unread package pattern`. The plan cannot rewrite a slice, a set, a wildcard segment,
  an escaped expression or a prefix that the test joins to another string. Update it in the commit of the move.
- Read each `unmatched mapping rule`. Its file moved earlier or exists only on another branch.
  Correct the rule if the file has a new name, because a broader rule then decides its owner.
- Check the source paths and dotted names in tracked text, including files without an extension.
  The plan projects code ownership, workflow filters, PMD types, service registrations and build selectors.
  A relative source filter must select the same files after the move.
  Check the Java package paths in the CI guide alongside the resource filters that keep their paths.
  The plan keeps each JaCoCo floor on every destination of the original production package.
  An empty coverage package, a missing mutation target or a source scan with no single destination stops the plan.
  The proof checks the full contents of each changed file, including the counts and reasons in architecture lists.
- Check the native table owners in `TableOwners.java`.
  Each owner follows its module declaration even when no architecture list mentions the table.
  The proof rejects changes to the set of tables.

The inventory identifies historical examples in decisions and test fixtures separately.
It updates live source links in decisions. A recorded test duration follows its test class if that class still exists.

The check reads source files. It cannot inspect deployed rows, external configuration or arbitrary runtime data flow.
If a name can persist, establish a stable contract and test old values before moving the class.
There is no command-line override. Correct an ambiguous mapping or add a focused test and a narrow rule for a proved use.

## Identify registry listeners

The registry only records listeners that run after commit.
The inventory lists plain Spring transaction listeners separately when the shipped
`spring.modulith.events.registry-trigger-annotation` selects
`org.springframework.modulith.events.ApplicationModuleListener`.
If the setting is missing or ambiguous, the inventory checks those listeners as possible registry targets.

## Run and prove the move

1. Run `vp run move:vertical pilot`. After the pilot lands, run `vp run move:vertical all` on the next clean base.
   The command plans all selected owners together. A completed scope has no paths left to move.
2. If the move adds a publication migration, fetch the latest main and run `vp run db:reorder` last.
   The command places the new file after migrations on main and in the queue.
   Only the filename timestamp can advance. Keep the generated change set ID and SQL intact.
3. Run `vp run move:proof pilot` or `vp run move:proof all` before committing.
   For a committed move, append the exact pre-move commit to the proof command.
   Keep the proof output with the review. Read every printed difference.
4. Compile the server and run the applicable architecture and behavior tests in the normal verification environment.
   Regenerate the ERD with `vp run db:generate-erd-docs`, and run the server's `databaseTest` task.
   A draft pull request runs neither. A split can expose foreign keys that stayed within one module.
   Check the dependencies that still cross owners. Keep module policy and behavior changes separate from the mechanical move.

The runner copies production and test sources into one temporary Maven project.
It uses `ChangeType` for individual types and nonrecursive `ChangePackage` for the remaining packages.
It preserves the original package declaration for siblings that stay and adds nullness metadata to new packages.
File-specific text recipes update the names in the inventory.
If the parser skips a declaration or leaves an import on the old class, a second OpenRewrite pass
uses `MoveFile` and `FindAndReplace` on the affected files.
The runner applies the result to the worktree only after the proof passes.
The changes remain unstaged. The source-only parser lacks the server dependency classpath.
Compilation must still check type resolution, imports and package-private access.

The proof reads the original Git blobs and computes the expected result independently of the recipe output.
It uses the same projection rules as the recipe to calculate the expected architecture stores.
It checks declarations, projected imports and the newly explicit imports that a split permits.
It prints changes to qualified references, literals, package metadata and external files.
It rejects unexpected paths, headers, body changes and unrelated edits.
If a check fails, correct the inputs and replay from a clean base.

Run `vp run gate:architecture-debt` after the move.
Its `check-moved-literals.ts` check scans only Java string literals in production and test code
for old class names whose mapped destinations now exist.
It reports the file, line and destination. Check the original listener IDs and request keys before you change a literal.
The full inventory checks package names, slash paths and non-Java tracked files when you plan,
apply, prove or replay a move.

## Rebase a feature across a move

Fetch the moved main branch. From a clean checkout that contains this tooling, run
`vp run move:rebase <local-feature-branch>`. Append a target revision to use it in place of `origin/main`.

The feature must have a linear history since the fork. The command detects a complete pilot or full move on the target.
It replays and proves the same scope on the fork and each feature revision **before** Git rebases the feature.
It creates signed commits on `<local-feature-branch>-over-move` and drops the temporary move commit during the rebase.
It preserves the original branch and does not push. A content conflict aborts the rebase.
Inspect any hook or signing failure on the new branch. Correct the cause and retry from the original history.
Do not resolve package renames by hand.

### Across the ten-owner move

The command needs a target that still has the preparation commit. The squash of #6985 hides that commit on `main`, and the pull request head keeps it.

- `PREP` is `9ff3057ed615e515866a67f3596a23f65f6c8d93`, the last commit with the old names.
- `MOVED` is `4076cf4785b7f5a7e392b6e923474277df2bc6e0`, the head of #6985.

1. Fetch both and stay on `main`: `git fetch origin main refs/pull/6985/head && git checkout --detach origin/main`.
2. Put the feature on `PREP` and resolve its content conflicts there: `git rebase --onto PREP <old-base> <feature>`.
   `<old-base>` is the last commit below the feature.
3. Return to `main` with `git checkout --detach origin/main`. Then run `vp run move:rebase <feature> MOVED`.
   Squash a long feature first, because the command replays the move for each commit.
4. Put the result on `main`: `git rebase --onto origin/main MOVED <feature>-over-move`.
5. Compare: `git range-diff PREP..<feature> origin/main..<feature>-over-move`. Only packages, imports, paths and grants may differ.
6. Compile the tests and run the architecture tier. Another commit on `main` can have added a use of an old name.

## When a list refuses an entry

`vp run gate:architecture-debt` accepts no new entry in a list that can only shrink, with or without a reason.
The architecture tests refuse the same use when no line lists it. A higher count is also a new use.
Do not edit the list. Change the code:

1. Read the entry. The type on the right belongs to another module, the owner.
   The first package below `de.tum.cit.aet.hephaestus` names the owner. For `integration`, the second package is part of the name.
2. Look for a published type of the owner that does the same.
   An owner publishes its root package and each package with `@NamedInterface`.
   Your module's `package-info.java` must name that interface in `allowedDependencies`.
3. If there is none, add a small one to the owner. Pass an ID or a value, not an entity or a repository.
4. If your module may not depend on the owner, the owner implements an interface that your module publishes.
   [ADR 0188](../../docs/decisions/0188-twelve-verticals-as-closed-modules-one-integration-framework.md) has the permitted dependencies.

For `open-modules.txt` and `moved-cycle-modules.txt`, remove the dependency that opens the module or closes the cycle.
A change that closes a module removes its name from `open-modules.txt`. Only that change can move two kinds of entries:

- The name of the module, to `moved-cycle-modules.txt`, if the module is still in a longer cycle.
- A use of a type of the module, from `moved-internal-uses.txt` to `hidden-types.txt`, with the same or a lower count.
A new name of a listed type also changes its entry, so the gate refuses the rename.
Remove the listed use first, or ask the maintainers.

## Remove the tooling

The rules for moved files, [nested.ts](nested.ts) and the evidence grants serve this move and the branches behind it.
Delete them after the last open branch is rebased across the move.

## Test the tooling

Run `node --test scripts/ci-contract.test.ts scripts/*vertical*.test.ts scripts/check-moved-literals.test.ts scripts/check-architecture-debt.test.ts` for the offline fixtures.
Run `node scripts/move-vertical.test.ts --rewrite` with Maven and JDK 25 for the OpenRewrite fixtures.
The tooling tests compare the database fixture with the generated change set.
The database tier runs `PublicationRewriteDatabaseTest` on PostgreSQL to check class boundaries,
explicit listener IDs, a repeated update and rollback.
