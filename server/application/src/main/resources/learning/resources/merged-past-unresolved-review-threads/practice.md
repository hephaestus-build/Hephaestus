---
name: Settle open threads before you merge
summary: Before you merge, bring each open review thread to an end and let whoever asked for changes look again.
---

## Why it helps

An open thread is a question that somebody still has.
After the merge, people move on, and the question may never get an answer.
If it was about a real problem, the problem is now part of the product.

It’s also about trust.
A reviewer whose doubts count has a reason to look closely next time.

## How to do it

1. Before you merge, look for open threads. GitHub and GitLab both show them in the change.
2. Answer or fix what’s open, then resolve the thread. If your team lets the reviewer resolve it, wait for them.
3. If someone asked for changes, ask them to look at your fix. Only they know whether it answers their doubt.
4. Look for a “don’t merge yet” in the comments. Check with its author before you go on.
5. If a point can wait, agree on that in the thread and link the issue that keeps it.

## An example

**Merged past a question**

> **Kim:** What happens if two people save at the same time?
>
> *Merged 10 minutes later.*

**Merged after an answer**

> **Kim:** What happens if two people save at the same time?
>
> **Author:** The second save fails with a message. I added a test for it in 7c1d.
>
> **Kim:** Great, thanks. *(resolved)*

In the first case the code may be right, but nobody knows.
In the second, the answer took one reply, and a test now keeps it true.

## When it fits

Use it at every merge after somebody reviewed the work.

A suggestion marked as optional doesn’t have to hold you up. Say what you decided and resolve it.
When something urgent is broken, a quick fix may go first. Come back to the open threads right after it.

## Learn more

- [About protected branches](https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-protected-branches/about-protected-branches), GitHub Docs. A repository can wait with the merge until every conversation is resolved.
- [Comments and threads](https://docs.gitlab.com/user/discussions/), GitLab Docs. The same setting on GitLab.
