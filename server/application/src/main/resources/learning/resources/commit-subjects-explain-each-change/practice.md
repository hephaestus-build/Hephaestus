---
name: Write commit subjects a reviewer can follow
summary: In the first line of each commit, name what the commit does, so that people understand it without opening the code.
---

## Why it helps

People meet your commit subject long after you wrote it.
They look for the change that broke something, or wonder why a line exists.
Often the subject is all they see, one line in a long list.

It helps during the review as well.
Good subjects in a row tell how you got from the start to the end.

## How to do it

1. Say what you did and to what: “Add a timeout to the upload call”.
2. Write it like an instruction. Git does the same with “Merge” and “Revert”.
3. If the reason isn’t obvious, leave a blank line and explain it below.
4. Before you push, run `git log --oneline` and read your list from bottom to top. Reword what you wouldn’t understand in a month.

Changing commits is easy while they’re only on your machine.
Once other people use them, leave them and do better with the next one.

## An example

**Tells nothing**

```text
wip
fix
fix
```

**Tells the story**

```text
Extract the retry helper
Add a timeout to the upload
Log failed uploads
```

Both lists could hold the same code.
With the first, you’d have to open all three commits to find the one about logging.
With the second, you already know which one to open.

## When it fits

Use it for every commit that will stay in the history.
Short is fine: “Update the changelog” says enough.
A prefix such as “feat:” is a habit of some teams. It doesn’t replace the words after it.

If your team squashes a change into one commit at the merge, the title of the pull request or merge request is what stays.
Then put your care there.

## Learn more

- [How to write a Git commit message](https://cbea.ms/git-commit/), Chris Beams, 2014. Seven short pieces of advice with examples.
- [Discussion in git-commit](https://git-scm.com/docs/git-commit#_discussion), Git. Why the first line matters: Git uses it as the title.
- [What makes a good commit message?](https://doi.org/10.48550/arXiv.2202.02974), Tian and others, 2022. A good message here says what changed and why. In five open-source projects, about 44% of the messages lacked one or both.
