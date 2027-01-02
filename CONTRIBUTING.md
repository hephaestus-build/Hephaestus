# Contribution Guidelines for Hephaestus

Read the [local development guide](https://docs.hephaestus.build/contributor/local-development) on how to set up your environment.

Repository tooling runs through Vite+ (`vp`).
The local development guide above gives the installation procedure.

## Maintenance Status

Hephaestus is a research project at TUM.
Development is active, but one person does most maintenance.
Maintainers triage issues and pull requests as time permits.
Security reports are the exception and get priority.
See [SECURITY.md](SECURITY.md) for how to report vulnerabilities privately.

## Signed Commits

A commit pushed to a branch in this repository must be signed.
Its commit email must resolve to the GitHub account that opened the pull request.
Before you commit, set `git config user.email` to an address verified on your account.
The repository refuses a push that carries an unsigned commit.

A pull request from a fork needs none of this.
GitHub creates and signs the commit that enters `main`.

Sign with the SSH key you already push with — [GitHub accepts an authentication key a second time as a signing key](https://docs.github.com/en/authentication/managing-commit-signature-verification/about-commit-signature-verification):

```bash
git config --global gpg.format ssh
git config --global user.signingkey ~/.ssh/id_ed25519.pub
git config --global commit.gpgsign true
```

Then register that public key on GitHub as a signing key.
Use Settings → SSH and GPG keys → New SSH key, with the key type **Signing Key**.
Alternatively, run `gh ssh-key add ~/.ssh/id_ed25519.pub --type signing`.
Until you register the key as a signing key, signatures made with it stay unverified.
`vp install` warns if this is not configured.

If a push is refused, sign the commits your branch already carries and force-push:

```bash
git rebase --exec 'git commit --amend --no-edit -S' origin/main
```

## Compliance

A pull request title, body, or commit message carries no harness or tool marker.
Examples are a `Claude-Session:` trailer, a "Generated with" line, and a session link.
`AGENTS.md` § Pull requests has the rule.
The `Validate PR` check from `pull-request-policy.yml` checks for these markers.
Its primary-author check follows the [commit identity policy](docs/contributor/ci-cd.mdx#quality-gates).
Keep the original authorship when a maintainer corrects another developer’s pull request.

A `Co-authored-by:` trailer is different.
It is Git's own way to record who or what worked on a commit.
The trailer can name a person or a model, and `Validate PR` accepts both.

Contributions that do not adhere to these guidelines will be rejected. We align with [GitHub Acceptable Use Policies](https://docs.github.com/en/site-policy/acceptable-use-policies).

## Issues

Open issues hold selected delivery work, each with an owner and a bounded *Done when*.
A selected change with an active pull request needs no second issue.
Triage incoming reports: select the work, or close it with a reason and a tracking link.
When selecting part of a larger proposal, narrow the issue to that commitment and move the rest to its topic Discussion.

Close an issue as **completed** only when every *Done when* bullet is implemented and verified.
Close unscheduled work as **not planned**, link its future home, and remove its milestone.
This does not mean fixed or rejected.
Retain the original report and Bug type for unresolved defects.
Record supported limitations in the owning documentation.

Do not defer material security, privacy, or tenancy defects without the accountable owner's explicit risk decision under the existing policy.
Do not close issues because they are old.

Milestones hold selected release commitments.
ADRs retain accepted decisions.
[Suggest an idea](https://github.com/hephaestus-build/Hephaestus/discussions/new?category=ideas) in GitHub Discussions.
Use the feature issue form when the work is ready to implement.
Discussions hold future direction and evidence links, not another task backlog.
Native operational controls, such as the dependency-approval dashboard, are exceptions.

An issue ships something.
Its *Done when* names changes a reviewer can find in the repository: code, a test, a gate, or a document.
It never names only a number, measurement, or verdict.

A measurement is a step toward one of those bullets, or comes from a harness that the issue ships.
The run itself is an operations action, not an issue that waits for it.
Record that action where it occurs, such as a release plan.

"Verify" and "audit" are not outcomes.
Do the verification while you write the issue.
File its results as bullets, or make the check a gate that ships.
Research has the same requirement: the artifact in the tree is the outcome.
If one review unit cannot ship the work, create a follow-up issue linked with `Part of`.

The [issue forms](.github/ISSUE_TEMPLATE) carry the shape. In a pull request, `Fixes #n` means every
bullet of that issue is met.
`Part of #n` means the issue stays open and says what remains.

## Contribution Process

After a pull that changes the lockfile, run `vp install`.
The [local verification guide](https://docs.hephaestus.build/contributor/local-verification) explains its changes to your Git hooks.

Run the tests of your change.
Before you push, run `vp run format`.
The hook then runs `check:push`: only checks that take seconds. It compiles nothing and runs no test.
CI compiles, builds and tests.

The local verification guide defines the scope and exclusions of each command, and when to run the complete `vp run check`.

1. **External contributors only**: Fork the Repository and create a branch.
2. **Create a feature branch**: Work on your changes in a separate branch.
3. **Follow pull request title guidelines**: Make sure your PR title follows the [Conventional Commits](https://www.conventionalcommits.org/) specification.
4. **Submit a pull request**: Once your work is complete, submit a pull request for review.

### Stacked Pull Requests

We encourage [stacked pull requests](https://docs.github.com/en/pull-requests/get-started/about-stacked-prs)
when a change has dependent steps that are easier to review separately. Each layer must be a coherent
review unit that builds, passes its applicable checks, and is safe to release before later layers. Use
one PR if separate layers would be artificial or incomplete.
Use separate PRs if the changes are independent.

Each layer follows the normal PR rules.
Include applicable tests and generated artifacts.
If the layer changes shipped code, add a changeset.
Base each PR on the layer below it, with the bottom PR based on `main`.
Merge reviewed, green layers from the bottom up.

The optional [`gh stack`](https://github.com/github/gh-stack) extension manages the branch and PR chain.
Follow GitHub's [stacked PR quickstart](https://docs.github.com/en/pull-requests/get-started/stacked-prs-quickstart).
This workflow is for branches in this repository.
If you work from a fork, use one PR or coordinate with a maintainer.

### The `preview` Label

To build and scan every image of a same-repository pull request, add the `ci:images` label.
[The `ci:images` label](https://docs.hephaestus.build/contributor/ci-cd#the-preview-label).

## Pull Request Title Guidelines

PR titles follow the [Conventional Commits](https://www.conventionalcommits.org/) specification.
`commitlint.config.ts` defines the allowed types and scopes shared by CI and local commit hooks.

### Format

```text
<type>[optional scope]: <description>
```

### Releases and Changesets (Important)

**Release ≠ deploy.**
Every PR that changes shipped code carries a changeset.
This includes `server/`, `webapp/`, `docker/`, and `extension/`, except tests and in-tree docs.
`Verify changesets` enforces this.
Commit types never affect version changes.

`.changeset/README.md` has the format and the rule for `major` before and after 1.0.0.
The [release management guide](https://docs.hephaestus.build/contributor/release-management) has the procedure.
The [compatibility policy](https://docs.hephaestus.build/admin/compatibility-policy) defines what a version number promises.

### Types and Scopes

A title with a type or scope that `commitlint.config.ts` does not list fails.
Pick the scope with these questions, in this order:

1. Is it a change to CI or to the docs only? Use `ci:` or `docs:` without a scope.
2. Does one module own the behavior that changes? Use its name, also when the code is in the web app.
   For example, a change to the Connections pages is `context`.
3. If not, where does the code live?
   Use `webapp` for the shared interface, and `server` for a change that spans several modules.
   Use `deploy` for Compose files, the chart, images and the database service.

A migration takes the scope of the module that owns the table.
Leave the scope out if none fits.

### Examples

**Valid pull request titles:**

- `fix(context): a workspace holds one Outline connection`
- `feat(mentoring): each answer says what Hephaestus used`
- `fix(webapp): feedback list no longer jumps while it loads`
- `refactor(server): reviews read practices through a published query`
- `fix(deploy): the PostgreSQL upgrade reserves disk space for each database`
- `ci: a type check never replays a cached pass after an edit`
- `docs: update installation instructions`
- `chore(deps): update test dependencies`

**Draft Pull Requests:**

If your pull request is still in progress, open it as a **Draft Pull Request**.
This shows that the work is not yet ready for review.
Do not add `[WIP]` to the title.

### Guidelines

- Start the description in lowercase, except for a name such as GitHub
- Do not end the description with a period
- Say what is different for the reader after the change, not which mechanism changed
  - ✅ "feedback list no longer jumps while it loads"
  - ❌ "add useDeferredValue to FeedbackList"
- Use an instruction such as "update test dependencies" if nothing is different for a reader
- Describe a security fix by the new behavior, not by how someone could use the fault
- Keep the entire title to at most 100 characters.
  Commitlint rejects a longer one
