---
name: Keep track of what you postpone
summary: When a request from a review has to wait, give it an issue and link that in the thread before you merge.
---

## Why it helps

“I’ll do it in the next change” is meant honestly.
Then the merge closes the page, the next task begins, and the promise lives only in a thread that nobody opens again.

An issue remembers for you.
It can also be planned, given to someone else, or dropped on purpose.

## How to do it

1. Agree with the reviewer that it can wait. They may see a risk that you don’t.
2. Open an issue. GitHub and GitLab can create one from the comment itself.
3. Write enough in it for someone who didn’t see the review.
4. Link it in the thread, then resolve the thread.
5. If you both find it isn’t worth doing, say that. Then no issue is needed.

## An example

> **Kim:** This loads all orders at once. That will be slow for large shops.

**Gets lost**

> Right, will do later.

**Stays visible**

> Right. Our largest shop has 300 orders today, so it’s not urgent.
> I opened #482 to load them in pages, with your comment in it.

The second reply says why it can wait, and where it waits.
When a shop with 10,000 orders signs up, someone finds #482 and knows what to do.

## When it fits

Use it when you agree that something should be done, but not in this change.

If it takes five minutes, do it now. That’s less work than an issue.
A problem that makes the change unsafe shouldn’t wait at all.

## Learn more

- [Handling pushback in code reviews](https://google.github.io/eng-practices/review/reviewer/pushback.html#later), Google. Why “later” so often means never.
- [Creating an issue from a comment](https://docs.github.com/en/issues/tracking-your-work-with-issues/using-issues/creating-an-issue#creating-an-issue-from-a-comment), GitHub Docs. The shortest way from a comment to an issue.
- [Move open threads to an issue](https://docs.gitlab.com/user/project/merge_requests/#move-open-threads-to-an-issue), GitLab Docs. The same on GitLab.
