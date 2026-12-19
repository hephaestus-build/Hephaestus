# Evals

This folder holds the evaluation harness for Hephaestus. @troyriverabusiness owns it.
CI approves the owner's pull request automatically when it changes only this folder, except package and build configuration.
The pull request merges after CI passes. See [Merge policy](../docs/contributor/ci-cd.mdx#merge-policy).

## Design

Read these contributor docs before you change the harness:

- [Mentoring evaluation](../docs/contributor/mentoring-evaluation.mdx) describes the evaluation layers, the scenario driver and scenario replay.
- [Feedback quality evaluation](../docs/contributor/feedback-quality-evals.mdx) describes how practice reviews are evaluated.
- [Mentoring terms](../docs/contributor/practice-review-glossary.mdx#mentoring-terms-planned) in the review glossary define **Scenario**, **Settle barrier** and **Observation stream**.

## Folders

| Folder | Content |
| --- | --- |
| `studies/` | One folder for each study. A study names its question, the versions that it compares and its cases. |
| `datasets/` | The cases. A case of the kind `scenario` holds the people, workspaces, records and timeline. |
| `criteria/` | The criteria that a result must meet, with their rubrics |
| `extensions/hephaestus-adapter/` | The code that drives the packaged server |
| `extensions/environment/` | The fakes for the integrations and the model, and the trace collector |
| `extensions/evaluators/` | The exact detectors and the model judges |
| `extensions/importers/` | The import of existing evaluation results |
| `test/` | The tests of the harness |

## Run the tests

Set up the repository with the [local development guide](../docs/contributor/local-development.mdx).
Then run the tests of this package from the repository root:

```bash
vp run test:evals
```
