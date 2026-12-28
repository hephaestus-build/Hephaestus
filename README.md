<div align="center">
  <h1>
    <img alt="Hephaestus" width="484" src="./docs/public/img/brand/hephaestus-lockup-dark.png#gh-dark-mode-only">
    <img alt="Hephaestus" width="484" src="./docs/public/img/brand/hephaestus-lockup-light.png#gh-light-mode-only">
  </h1>
  <!-- The headline, the tagline, the lead and the scope line: docs/contributor/practice-feedback-language.mdx § Tagline and lead. -->
  <h3>Your personal AI mentor.</h3>
  <p><strong>Hephaestus gets to know you and helps you grow.</strong></p>
  <p>Set a goal, talk through a decision, or practice a difficult conversation.</p>
  <p>Open source, from the Technical University of Munich. Works with GitHub and GitLab today.</p>

  <p>
    <a href="https://docs.hephaestus.build/next/user/ask-hephaestus#try-something-out"><strong>What can I ask?</strong></a> ·
    <a href="https://docs.hephaestus.build/"><strong>Docs</strong></a> ·
    <a href="https://docs.hephaestus.build/admin/first-steps"><strong>Self-host</strong></a> ·
    <a href="#contributing"><strong>Contribute</strong></a>
  </p>
  <p>
    <a href="https://github.com/hephaestus-build/Hephaestus/releases"><img alt="Latest Hephaestus release" height="20" src="https://img.shields.io/github/v/tag/hephaestus-build/Hephaestus?sort=semver&amp;include_prereleases&amp;label=release"></a>
    <a href="https://github.com/hephaestus-build/Hephaestus/actions/workflows/cicd.yml?query=branch%3Amain"><img alt="Hephaestus CI status on main" height="20" src="https://github.com/hephaestus-build/Hephaestus/actions/workflows/cicd.yml/badge.svg?branch=main"></a>
    <a href="https://scorecard.dev/viewer/?uri=github.com/hephaestus-build/Hephaestus"><img alt="Hephaestus OpenSSF Scorecard report" height="20" src="https://img.shields.io/ossf-scorecard/github.com/hephaestus-build/Hephaestus?label=OpenSSF%20Scorecard&amp;style=flat"></a>
    <a href="./LICENSE"><img alt="MIT license" height="20" src="https://img.shields.io/github/license/hephaestus-build/Hephaestus?style=flat"></a>
  </p>
  <p><a href="./FOUNDATIONS.md"><strong>Foundations</strong></a>: the purpose of Hephaestus and the principles behind it.</p>
</div>

## Before and after a difficult conversation

You often say yes to deadlines you cannot meet.
[Set a private goal](https://docs.hephaestus.build/next/user/our-work#your-goal) to give more realistic estimates.
Choose the workspace where Hephaestus can use it in private answers in the app.
Before your next meeting, ask Hephaestus to play a teammate who needs a demo today.

<div align="center">
  <img alt="You practice pushing back on a deadline. You offer charts today and filters on Friday. Hephaestus asks how you would find out what the customer needs for the demo." src="./docs/images/readme/landing-hero-dark.png#gh-dark-mode-only" width="576">
  <img alt="You practice pushing back on a deadline. You offer charts today and filters on Friday. Hephaestus asks how you would find out what the customer needs for the demo." src="./docs/images/readme/landing-hero-light.png#gh-light-mode-only" width="576">
</div>

After the meeting, return to the conversation and tell Hephaestus what happened.
You might ask, “We agreed on a smaller demo, but I still worked late. What did I miss when I estimated the work?”

## Learn from a change you made

A pull request fixes how a web shop rounds discounts, but adds no test.
Hephaestus checks it against a practice, a way of working that the team agreed on: **Include tests with the change**.
It cites the two lines of the cart total that changed, and says that no test checks a discounted total.
Its next step: add a test that takes 15% off 9.99 and expects 8.49.
The author adds the test, and the next review finds it.

[Follow this example](https://docs.hephaestus.build/user/practice-feedback-example). The shop and the pull request are made up, and you do not need to sign in.

Other practices cover writing an issue someone can act on, reviewing a change, or handling failure.
Hephaestus ships a catalog of practices, and a team can write its own.

## How it works

1. **You choose what to work on.**
   [Talk through a decision](https://docs.hephaestus.build/next/user/ask-hephaestus#try-something-out) or practice what to say.
   If your workspace gives you a [Mentoring Plan](https://docs.hephaestus.build/next/user/your-mentoring-plans), you can adjust the milestones for yourself.
2. **Hephaestus can draw on your work.**
   It reads pull requests, merge requests, issues and reviews from connected repositories.
   It can also use selected Outline collections and messages in Slack channels where it announced monitoring.
   You can turn off use of your own channel messages.
3. **It gives feedback on your team's practices.**
   When a review finds a problem it can point to in your work, it can suggest a next step.
   Feedback can appear on your work, on your Practice profile, or in a conversation.
4. **You decide what to do.**
   Fix the work, ask Hephaestus why, ask for an example, or disagree.
   Your Practice profile keeps recurring feedback and what is going well, so you can find it again.

Feedback is about your work, without scores, grades or ranks.
AI writes it and can make mistakes, so check it against the evidence it cites.

Each member chooses which AI may answer their questions to Hephaestus: **In-house**, **Cloud**, or **No AI**.
**In-house** allows only models that their organization declares it runs. **Cloud** also allows models that their organization declares a cloud provider runs.
Hephaestus does not review the work of a member who chose **No AI**.
See [who can see what](./docs/user/privacy.mdx#who-can-see-what).

<div align="center">
  <img alt="Practice profile: four practices in three groups, and one feedback card that says reviewers cannot see how to check a change." src="./docs/public/img/user/practice-profile/overview.dark.webp#gh-dark-mode-only" width="1024">
  <img alt="Practice profile: four practices in three groups, and one feedback card that says reviewers cannot see how to check a change." src="./docs/public/img/user/practice-profile/overview.light.webp#gh-light-mode-only" width="1024">
</div>

## Ways to use it

- **Learners and developers:** your course or team sets Hephaestus up.
  Ask them for its address, sign in there, then follow [Getting started](https://docs.hephaestus.build/user/getting-started).
- **Educators and team leads:** use a workspace for a course or a project team.
  The workspace admin chooses the practices and decides whether feedback also posts on the work.
  [Set up a workspace](https://docs.hephaestus.build/user/workspace) shows how.
- **Admins and self-hosters:** you need one Linux host or a Kubernetes cluster, and an AI provider.
  You also need a GitHub App, or a GitLab instance: gitlab.com or self-managed.
  [First steps](https://docs.hephaestus.build/admin/first-steps) takes you from a login provider and the first admin to the first practice review.
  [Install on one host (k3s)](https://docs.hephaestus.build/admin/k3s) and the [Helm chart guide](https://docs.hephaestus.build/admin/kubernetes) cover the installation.
- **Researchers:** Hephaestus is the research platform for a study at TUM.
  [The research behind Hephaestus](https://docs.hephaestus.build/next/user/research) describes the study and the choice to take part.

## What connects today

| Source | What Hephaestus does with it | Who sets it up |
| --- | --- | --- |
| GitHub | Reviews pull requests, issues and code | The instance operator creates a GitHub App |
| GitLab, gitlab.com or self-managed | Reviews merge requests, issues and code | The instance operator turns it on |
| Slack | Questions about team practices in direct messages, and monitored channels | The instance operator, then a workspace admin. For direct messages, each member links their own Slack account |
| Outline | Uses selected documents in answers and reviews | The instance operator, then a workspace admin |
| Chrome extension | Lets you request a review and find comments for you on GitHub and GitLab | Your instance allows it |

[What connects to a workspace](https://docs.hephaestus.build/user/integrations#what-connects-to-a-workspace) has the details.

[MIT](./LICENSE) ·
[Helm chart](https://docs.hephaestus.build/admin/kubernetes) ·
[Signed releases with SBOM and provenance](https://docs.hephaestus.build/admin/release-image-lock)

> [!IMPORTANT]
> **Hephaestus 1.0 is in release candidates.**
> Until 1.0.0, run the latest candidate, also in production.
> Only the latest release has support ([Support statement](https://docs.hephaestus.build/admin/compatibility-policy#support-statement)).
> Read the release notes before every upgrade.
>
> Version 1.0.0 starts the compatibility promise for upgrades, configuration, the Helm chart, and the REST API:
> [compatibility policy](https://docs.hephaestus.build/admin/compatibility-policy) ·
> [1.0 milestone](https://github.com/hephaestus-build/Hephaestus/milestone/5).

## Get started

- **Run your own deployment:** do stages 1 and 2 of the [first steps](https://docs.hephaestus.build/admin/first-steps) first.
  They set up a login provider and the first admin.
  Then install. On one Linux host, `k3s-install.sh` installs k3s and the Helm chart ([Install on one host (k3s)](https://docs.hephaestus.build/admin/k3s)).
  On a Kubernetes cluster, install the [Helm chart](https://docs.hephaestus.build/admin/kubernetes#install).
  After the install, continue the first steps at stage 3.
- **Sign in to an existing deployment:** if your team already has a workspace, sign in at its address.
  The [user guide](https://docs.hephaestus.build/user/overview) explains what you see.
- **Upgrade:** read the release notes and the [upgrade guide](https://docs.hephaestus.build/admin/upgrade).
  Then test the upgrade in staging.
- **Contribute:** start with the
  [local development guide](https://docs.hephaestus.build/contributor/local-development).
  It also shows how to explore the UI components in Storybook.

## Get help

- Ask usage and installation questions in [Support](https://github.com/hephaestus-build/Hephaestus/discussions/categories/support).
- Propose a change in [Ideas](https://github.com/hephaestus-build/Hephaestus/discussions/categories/ideas).
  A discussion can explore a proposal before it becomes selected work.
- [Report a bug](https://github.com/hephaestus-build/Hephaestus/issues/new?template=bug.yml) or [an accessibility barrier](https://docs.hephaestus.build/user/accessibility).
- For a personal data request, use the privacy contact in **Privacy** on your instance. Keep personal data out of public issues.
- Report security vulnerabilities privately as described in [SECURITY.md](./SECURITY.md).

## Contributing

Contributions are welcome.
The server is Java with Spring Boot, the web app is React and TypeScript, and the docs are MDX.
Pick an issue labelled [good first issue](https://github.com/hephaestus-build/Hephaestus/labels/good%20first%20issue) or [help wanted](https://github.com/hephaestus-build/Hephaestus/labels/help%20wanted), then set up the project with the [local development guide](https://docs.hephaestus.build/contributor/local-development).
[CONTRIBUTING.md](./CONTRIBUTING.md) explains change proposals, quality checks, pull requests, and what to expect from triage.
The [Code of Conduct](./CODE_OF_CONDUCT.md) governs participation in the project.

## Project origins

The [Applied Education Technologies](https://aet.cit.tum.de/) research group at the Technical University of Munich maintains Hephaestus under the [MIT license](./LICENSE).
Felix T.J. Dietrich leads the project.
Prof. Dr. Stephan Krusche leads the research group and guides the project.
[About Hephaestus](https://hephaestus.build/about) introduces the contributors.
To cite Hephaestus, use [CITATION.cff](./CITATION.cff).

<p align="center">
  <strong>Developed by</strong><br><br>
  <a href="https://aet.cit.tum.de/#gh-dark-mode-only">
    <img alt="Applied Education Technologies" align="middle" hspace="12" src="./docs/public/img/readme-brand/aet-mark-dark.svg#gh-dark-mode-only" height="72">
  </a>
  <a href="https://aet.cit.tum.de/#gh-light-mode-only">
    <img alt="Applied Education Technologies" align="middle" hspace="12" src="./webapp/public/brand/aet-mark.svg#gh-light-mode-only" height="72">
  </a>
  <a href="https://www.tum.de/en/#gh-dark-mode-only">
    <img alt="Technical University of Munich" align="middle" hspace="12" src="./docs/public/img/readme-brand/tum-logo-dark.svg#gh-dark-mode-only" height="56">
  </a>
  <a href="https://www.tum.de/en/#gh-light-mode-only">
    <img alt="Technical University of Munich" align="middle" hspace="12" src="./webapp/public/brand/tum-logo.svg#gh-light-mode-only" height="56">
  </a>
  <br>
  <sub><a href="https://aet.cit.tum.de/">Applied Education Technologies</a> · <a href="https://www.tum.de/en/">Technical University of Munich</a></sub>
</p>
