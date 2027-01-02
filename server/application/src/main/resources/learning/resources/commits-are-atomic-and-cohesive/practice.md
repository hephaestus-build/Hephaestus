---
name: Keep each commit to one logical change
summary: Put one change with everything it needs into each commit, and give unrelated work its own.
---

## Why it helps

A commit is the smallest thing you can undo, move or look at on its own.
If a bug fix shares its commit with a cleanup, you can’t take one back without the other.

Commits like this help the reviewer, too.
They can follow one idea at a time, and skip the one that only reformats.

## How to do it

1. Commit when one thing works, before you start the next.
2. Keep together what belongs together: the fix and its test, the feature and its translation.
3. If you notice something else on the way, commit it separately.
4. If everything is already mixed, `git add -p` lets you choose single parts of a file.
5. Before you push, look at the list. Each commit should leave the project working.

## An example

**Two things in one**

```text
Fix paging, reformat
  paging.ts    3 lines changed
  format.ts  412 lines changed
```

**One thing each**

```text
Fix paging: the last page was missing
  paging.ts    3 lines changed
Reformat the output code
  format.ts  412 lines changed
```

In the first commit, three lines that matter hide among 412 that don’t.
If the new paging causes trouble, undoing it also undoes the formatting.
In the second, a reviewer knows where to look, and each part can go back alone.

## When it fits

Use it for the commits you share.
While you explore, commit as messily as you like and tidy up before you push.

The number of files says nothing. Renaming a function can touch 50 files and is still one change.
If your team squashes at the merge, the same idea applies to the whole pull request or merge request.

## Learn more

- [Separate your changes](https://docs.kernel.org/process/submitting-patches.html#separate-your-changes), the Linux kernel. One change per patch, and each one leaves the kernel working.
- [Interactive staging](https://git-scm.com/book/en/v2/Git-Tools-Interactive-Staging), Pro Git. How to split mixed work into commits.
