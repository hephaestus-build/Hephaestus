---
name: Show when your change is ready
summary: Keep unfinished work in draft, and ask for a review once nothing in the change says it’s still open.
---

## Why it helps

Reviewers plan their time by what you signal.
If a change looks ready but says “still missing the error case”, they can’t tell what to do.
Some wait, some review code that you’ll rewrite tomorrow.

A clear signal makes it easy to share early, too.
In a draft, nobody mistakes your sketch for the result.

## How to do it

1. Open the pull request or merge request as a draft while you’re still working.
2. If you want early thoughts, say on what. “Is this the right place for the cache?” is a good question for a draft.
3. When you’re done, read the title, the text and your own notes in the code. Finish what’s open, or say where it goes.
4. Remove “WIP” and similar words, then mark it as ready.
5. If you find a bigger problem later, turn it back into a draft. That’s normal.

![If the work is unfinished, three steps follow in order. First, open a draft. Next, finish the work and settle your own to-dos. Last, mark it ready to ask for review.](draft-to-ready.svg)

## An example

**Two signals at once**

> **WIP: timeout** · Ready for review
>
> TODO: handle the case without a network.

**One clear signal**

> **Stop a request after 10 seconds** · Ready for review
>
> Retrying after a timeout is not part of this change. It’s in #482.

In the first, the button says “ready” and the words say “not yet”.
In the second, something is missing as well.
The difference is that the author decided it, and says where it went.

## When it fits

Use it for every change that other people can see before it’s merged.
For a tiny fix you can skip the draft and open it when it’s ready.

“Don’t merge before Friday” is fine on a finished change.
It’s about the merge, and the review can start.

## Learn more

- [Draft pull requests](https://docs.github.com/en/pull-requests/collaborating-with-pull-requests/proposing-changes-to-your-work-with-pull-requests/about-pull-requests#draft-pull-requests), GitHub Docs. What a draft does and what happens when you mark it as ready.
- [Draft merge requests](https://docs.gitlab.com/user/project/merge_requests/drafts/), GitLab Docs. The same on GitLab.
