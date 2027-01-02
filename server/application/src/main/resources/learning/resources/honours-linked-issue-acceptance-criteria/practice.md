---
name: Say which acceptance criteria are done
summary: When your change answers an issue, say which of its points you finished and what happens with the rest.
---

## Why it helps

When an issue closes, people assume that everything in it is done.
If one point was left out, it disappears with the issue, and somebody finds the gap weeks later.

A short note also guides the review.
Your reviewer can hold the change next to the points, and doesn’t have to guess what you left out on purpose.

## How to do it

1. Before you ask for a review, open the issue again and read its points. You may have forgotten one.
2. In the description, name the points this change finishes.
3. Name what you leave out, and where it goes: another issue, or dropped for a reason.
4. If points are left and the issue should stay open, write “Part of #57”. “Closes #57” would close it.

## An example

**Hides a gap**

> Closes #57

**Shows the whole picture**

> Closes #57
>
> Done: login and password reset.
> The limit for failed attempts needs a decision first, so it moved to #61.

The first line is enough for GitHub or GitLab to close the issue.
It isn’t enough for a person, who can’t see that the limit is missing.
The second takes half a minute to write, and nothing gets lost.

## When it fits

Use it when the issue lists what should be true at the end, as a checklist or in sentences.
You don’t have to copy the list. Two sentences are often enough.

If the issue is a single point and your change does exactly that, the link says it all.

## Learn more

- [Linking a pull request to an issue](https://docs.github.com/en/issues/tracking-your-work-with-issues/using-issues/linking-a-pull-request-to-an-issue), GitHub Docs. Which words close an issue at the merge.
- [Managing issues](https://docs.gitlab.com/user/project/issues/managing_issues/), GitLab Docs. The same on GitLab.
