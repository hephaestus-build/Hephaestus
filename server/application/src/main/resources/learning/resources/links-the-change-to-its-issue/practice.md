---
name: Link the change to the issue it implements
summary: Name the issue in your pull request or merge request, so that people can get from the change to what was asked for.
---

## Why it helps

Your change is the answer. The issue holds the question.
A reviewer who can read both sees whether they fit together.

The link works the other way, too.
Someone who waits for the feature opens the issue and sees that it’s on its way.

## How to do it

1. Write the number in the description. GitHub and GitLab turn it into a link on both sides.
2. If the change finishes the issue, write “Closes #12”. It closes at the merge into the default branch.
3. If it’s one step of several, write “Part of #12”. The issue stays open.
4. Select the link once and check that it’s the right issue.
5. If there’s no issue, decide whether the change needs one. If not, let the description explain the need.

## An example

**Leaves a gap**

> **Add login**

**Connects the two**

> **Add login**
>
> Part of #12. Resetting a password comes next.

In issue #12, the team had agreed to support sign-in without a password later on.
A reviewer of the first change can’t know that and may approve something that gets in the way.
With the link, it takes one look.

## When it fits

Use it when your team plans its work in issues.

A corrected typo, an update from a bot or a release often has no issue, and doesn’t need one.
If you notice only now that the work is larger than a small fix, it’s not too late to open an issue.

## Learn more

- [Linking a pull request to an issue](https://docs.github.com/en/issues/tracking-your-work-with-issues/using-issues/linking-a-pull-request-to-an-issue), GitHub Docs. All the words that close an issue.
- [Crosslinking issues](https://docs.gitlab.com/user/project/issues/crosslinking_issues/), GitLab Docs. Links from commits, branches and merge requests.
