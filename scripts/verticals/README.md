# Move server packages

Each Java class belongs to one of twelve owners or to the platform.
This tooling moved the classes there. It also moves the folders inside an owner.
It replays both moves on the branches that started before them.

Use a clean worktree. Run `vp install --frozen-lockfile` at the repository root. The tooling needs only Node.

## Rebase a branch over the move

Let `<target>` be the main that has the move. Let `<before>` be the commit before the move on the branch of the move.
Each branch prepares some classes by hand first, so the main commit before the merge is not enough.
These commands print `<before>` for the move to the owners and for the folders of Connections:

```sh
git log -1 --format=%P --grep "move every class to one of the twelve owners" origin/build/twelve-owners
git log -1 --format=%P --grep "Connections has its planned folders" origin/refactor/connections-folders
```

1. Rebase the branch onto the last commit before the move. Resolve each conflict here, where the old names still apply.

   ```sh
   git fetch origin
   git switch <branch>
   git rebase <before>
   ```

2. Replay the move on the branch. Run this in a clean checkout of the target, which has the tooling.

   ```sh
   git switch --detach <target>
   vp install --frozen-lockfile
   vp run move:rebase <branch> <target> <before>
   ```

   The command moves and proves the fork and each commit of the branch before it changes a branch.
   It then writes the signed commits to `<branch>-over-move`. It keeps `<branch>`, and it does not push.

3. Read each `REVIEW` line. It is a name that the branch adds and that the move cannot decide, such as a class name in a string.
   Correct it on `<branch>-over-move`.
4. Run `vp run format`, compile the server and run the tests that the branch touches.
   Run `vp run gate:architecture-debt`.

The branch must have a linear history. One replay takes one to two minutes for each commit, so squash a long branch first.
If the branch and the target changed the same lines, the command stops. `<branch>-over-move` then has the moved commits on the old base.
Run the `git rebase` that the command prints, on `<branch>-over-move`, and resolve the conflict there. Keep the new names.
Do not change package names by hand.

If the plan reports a `destination collision`, the branch does not contain `<before>`. Repeat step 1.

## Read the plan

Run `vp run move:plan`. To inspect another commit without a checkout, append its revision.
The command writes its reports to `.context/verticals/` and replaces the earlier ones.

| File               | Contents                                                                                                     |
| ------------------ | ------------------------------------------------------------------------------------------------------------ |
| `paths.tsv`        | One row for each Java file that moves, with its source and destination.                                      |
| `inventory.txt`    | Source locations that use names outside Java references, including possible persisted names.                 |
| `publications.tsv` | Each changed event type and listener ID, with its old and new names.                                         |
| `publications.xml` | Preview of the Liquibase change set and rollback. The file exists only if a publication name changes.        |
| `blocked.txt`      | Names that need a decision before the move. A nonempty file stops the move. A rebase compares it per commit. |
| `proof.txt`        | Each change that the proof accepted, for the review.                                                         |

[homes.json](homes.json) gives the place of a package or a class. [mapping.json](mapping.json) gives the owner from the first move.
Together they find the final place from any name that a class had before. A home of a class has precedence over a home of its package.
A home in the tests has precedence over the home of the production package.
A home can lead to a package that has a home of its own. The plan follows each step to the last one, so a later move
adds only the homes for the names of today.
The `interfaces` of homes.json name the interface that a folder publishes after the move, where two interfaces meet
or the folder has a new name. A module then keeps one grant for it.
The `names` of homes.json give a class at its last place, or a type inside it, a new name.
If a type inside a class became a class of its own, give its full new address.
The gate follows that address only if the class is there and the old class no longer declares the type.
Only `gate:architecture-debt` reads them. The move tool moves a class and never renames it.
A class without a home, a tie or a destination collision stops the plan.
The migration classes in `src/migrations/java` keep their names, because applied changelogs name them.

For a split named interface, the plan checks which types each production module uses.
Review changes to the interface and its consumers in the proof.
If two packages become one, one package description stays and the proof prints the others.

## Resolve names before the move

Review the inventory on the **old** tree.

- Before you rename an event type or listener ID, commit a [migration fragment](../../.migration/README.md)
  on the move branch. Start its heading with `#### 🔴 Stop every role` and name `event_publication` in the body.
  An old server can write obsolete names after the migration runs. Each move has its own fragment. A host that follows `main` omits the Helm rollback only for a heading that it did not run yet.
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
- The move updates each qualified Java type in code, comments and Javadoc, including in `package-info.java`.
  It keeps labels and member names. The proof rejects a type at its old path.
- Read each `bare package name`. An architecture test can join such a name to the base package.
  The plan cannot rewrite it. Update the list in the commit of the move.
- Read each `package pattern (… gained, … lost)`. The package receives or loses classes in the move.
  Decide whether the rule or the exemption must cover the new set.
- Read each `unread package pattern`. The plan cannot rewrite a slice, a set, a wildcard segment,
  an escaped expression or a prefix that the test joins to another string. Update it in the commit of the move.
- Read each `unmatched home`. Its file moved earlier or exists only on another branch.
  Correct the home if the file has a new name, because the home of its package then decides its place.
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
There is no command-line override. Correct an ambiguous home or add a focused test and a narrow rule for a proved use.
If only a person can decide a name, add its line from `blocked.txt` to [settled-by-hand.json](settled-by-hand.json)
with the decision before the move. Make the decided change in the commit after the move, and empty the file there.
The plan stops on a decision that no open name needs.

## Identify registry listeners

The registry only records listeners that run after commit.
The inventory lists plain Spring transaction listeners separately when the shipped
`spring.modulith.events.registry-trigger-annotation` selects
`org.springframework.modulith.events.ApplicationModuleListener`.
If the setting is missing or ambiguous, the inventory checks those listeners as possible registry targets.

## Run and prove the move

1. Run `vp run move:vertical`. It stops if a name is open. A tree without a class to move does not change.
2. If the move adds a publication migration, fetch the latest main and run `vp run db:reorder` last.
   The command places the new file after migrations on main and in the queue.
   Only the filename timestamp can advance. Keep the generated change set ID and SQL intact.
3. Run `vp run move:proof` before committing. For a committed move, append the exact pre-move commit.
   Keep the proof output with the review. Read every printed difference.
4. Compile the server and run the applicable architecture and behavior tests in the normal verification environment.
   Regenerate the ERD with `vp run db:generate-erd-docs`, and run the server's `databaseTest` task.
   A draft pull request runs neither. A split can expose foreign keys that stayed within one module.
   Check the dependencies that still cross owners. Keep module policy and behavior changes separate from the mechanical move.

[rewrite.ts](rewrite.ts) changes each file in one pass. It replaces the types, the names of the inventory and the package line.
It adds an import for each class that leaves the package and removes an import of a class that ends in the same package.
It sorts the imports as Spotless does. It writes to the worktree only after the proof passes. The changes remain unstaged.
Compilation must still check type resolution and package-private access.

[proof.ts](proof.ts) reads the original Git blobs and computes the expected result apart from the rewrite.
Both use the same projection rules for the architecture lists.
The proof checks declarations, each import that appears or disappears, and the full body of every file.
It prints changes to qualified references, literals, package metadata and external files.
It rejects unexpected paths, headers, body changes and unrelated edits.
If a check fails, correct the inputs and replay from a clean base.

Run `vp run gate:architecture-debt` after the move.
Its `check-moved-literals.ts` check scans only Java string literals in production and test code
for old class names whose destinations now exist.
It reports the file, line and destination. Check the original listener IDs before you change a literal.
The full inventory checks package names, slash paths and non-Java tracked files when you plan,
apply, prove or replay a move.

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

An entry of `published-types.txt` names a type that its own module publishes, not a use of it.
Move the type to a subpackage without `@NamedInterface`, or remove the annotation from the type.
An annotated type also publishes the types in its public methods and constructors, unless it sets `propagate = false`.
If another module needs it, publish a record or an interface instead, as in step 3.

A package move can expose a use that was within one module. The gate compares the list with the base commit and accepts the line if:

- the change moves the caller or the used class to its home, and
- the base source of the caller already uses that class, and
- the line writes its count, and the count is not above the one that a list of the base has for the use.

This applies to `hidden-types.txt`, `moved-entity-uses.txt`, `moved-repository-uses.txt`
and the lists of table reads. For a table read without a previous entry, the base source must name the table in a string.
For an inferred type, the caller must move with the same code and equivalent imports.
`moved-mentor-packages.txt` takes a package if each class below it was outside the Mentor on the base, or below a listed package.
Each line still needs a reason.

A class that arrives in the Mentor and implements the privacy SPI of Accounts goes to `mentor.adapter.privacy`, not to `moved-mentor-packages.txt`.
The rules for the Mentor's own code pass over that package by its role, except the rules for its telemetry.
`MentorPrivacyArchitectureTest` admits only these adapters and their helpers to it.
A class that moves gets a home in `homes.json`, so the gate follows its entries to the new name.

For `open-modules.txt` and `moved-cycle-modules.txt`, remove the dependency that opens the module or closes the cycle.
When you close a module, remove its name from `open-modules.txt`.
If the module still belongs to a cycle, move its name to `moved-cycle-modules.txt` in the same change.

The gate rejects each new use in `hidden-types.txt`, even when you close a module.
A new name of a listed type also changes its entry.
Add the name to `names` in `homes.json`, so the gate follows the entry. Without that line the gate refuses the rename.

## Remove the tooling

The homes, the mapping and the rules for moved files serve this move and the branches behind it.
Delete them after the last open branch is rebased over the move.

## Test the tooling

Run `node --test scripts/ci-contract.test.ts scripts/*vertical*.test.ts scripts/check-moved-literals.test.ts scripts/check-architecture-debt.test.ts`.
The tests need no database.
The tooling tests compare the database fixture with the generated change set.
The database tier runs `PublicationRewriteDatabaseTest` on PostgreSQL to check class boundaries,
explicit listener IDs, a repeated update and rollback.
