---
name: Keep generated files out unless there’s a reason
summary: Commit what people wrote, and leave out what a tool can make again, unless your project tracks it on purpose.
---

## Why it helps

Build results can change with every build.
In a repository they fill the review with lines that nobody wrote and cause conflicts that nobody can solve by reading.

They can also be wrong without anyone noticing.
The source says one thing, and the old build next to it does another.

## How to do it

1. Look at the list of files before you commit. Does it contain something you never opened?
2. Add build folders, logs and reports to the project’s `.gitignore`.
3. Put files of your own editor or computer into your personal ignore file. Git finds it through `core.excludesFile`.
4. If a file is already tracked, an ignore rule isn’t enough. Remove it with `git rm --cached` and commit that.
5. If your project tracks a generated file on purpose, make it again with the tool. Don’t edit it by hand.

## An example

**The review drowns**

```text
src/cart.ts             4 lines changed
dist/cart.min.js    1,906 lines changed
```

**The review shows your work**

```text
src/cart.ts             4 lines changed
.gitignore              1 line added: dist/
```

Everything in `dist/` can be built from `src/` at any time.
Without it, the reviewer reads four lines.
Two people can change the cart on the same day, and get no conflict in a file that neither of them wrote.

## When it fits

Use it for everything your tools make while you work.

Some generated files belong in the repository.
A lockfile makes sure that everybody gets the same packages. A generated client may save others an extra tool.
When you track one, write down how to make it again.

## Learn more

- [gitignore](https://git-scm.com/docs/gitignore), Git. The patterns, and where each kind of rule belongs.
- [gitignore templates](https://github.com/github/gitignore), GitHub. A starting point for many languages and tools.
