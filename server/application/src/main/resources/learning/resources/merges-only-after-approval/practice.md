---
name: Merge only after someone else approved
summary: Let another person look at your change and approve it before you merge.
---

## Why it helps

You know what you meant, so you read what you meant.
Someone else reads what’s there. They see the missing case and the name that only makes sense to you.

It also means that two people know this code.
If you’re on holiday when it breaks, someone can help.

## How to do it

1. Ask someone who knows the area, or someone who should get to know it.
2. Wait for a clear approval. “Looks good at first glance” may come before the real look.
3. If you change more than a detail after the approval, ask for another look. They approved what they saw.
4. If someone asked for changes, get their answer. An approval from another person doesn’t settle it.
5. If nobody answers, remind them kindly or ask someone else.

You can press the merge button yourself. What counts is the second pair of eyes before it.

## An example

**Approved something else**

> *Kim approved these changes.*
>
> *Author pushed 3 commits: “Also move the payment code”.*
>
> *Author merged.*

**Approved what was merged**

> *Author pushed 3 commits: “Also move the payment code”.*
>
> **Author:** Kim, I moved the payment code after your review. Could you look at that part again?
>
> *Kim approved these changes. Author merged.*

In the first case, the change has an approval, but nobody has seen the payment code.
The second costs one message.

## When it fits

Use it whenever you work with other people on a project.

If you work alone, you can’t ask anyone. Reading your own change the next morning helps a little.
When something is down, a fix may have to go out at once. Ask for the review right afterwards.

## Learn more

- [About protected branches](https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-protected-branches/about-protected-branches), GitHub Docs. How a team can make the approval part of the merge.
- [Merge request approval settings](https://docs.gitlab.com/user/project/merge_requests/approvals/settings/), GitLab Docs. What happens to an approval when new commits arrive.
