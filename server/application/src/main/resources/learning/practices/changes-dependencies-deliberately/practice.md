---
name: Change dependencies deliberately
summary: When you add a dependency or make a big update, know what you need it for, and write the reason where your team can see it.
---

## Why it helps

A package is quick to add and hard to remove.
Its bugs, its updates and its security problems become yours, for as long as you use it.

A written reason helps later.
When the package is abandoned or has a serious flaw, someone has to decide what to do. They’ll want to know why it’s there.

## How to do it

1. Ask whether you need it. The language or a package you already have may do the job.
2. Look at it before you add it: is it maintained, what does it bring along, does the license fit?
3. Check the name letter by letter. Fake packages with similar names exist.
4. Let the package manager change the files, and commit the lockfile together with the manifest.
5. Write one sentence on what you need it for. For a big update, say what it changes for you.

## An example

**Says what**

> Add `yaml-lite`

**Says what for**

> Add `yaml-lite` to change config files without losing the comments people wrote in them.
> Our current parser drops comments, and its maintainers don’t plan to change that.

The manifest already shows that the package is new.
The second text lets a reviewer ask whether there’s another way.
If your parser learns to keep comments one day, you’ll know that `yaml-lite` can go.

## When it fits

Use it when you add, replace or remove a dependency, or move to a new major version.

Small updates from a bot don’t need a sentence each.
Let the tests run, and have a quick look at what changed.

## Learn more

- [Concise guide for evaluating open source software](https://best.openssf.org/Concise-Guide-for-Evaluating-Open-Source-Software), OpenSSF. A list of questions to ask before you add a package.
- [Dependency management](https://abseil.io/resources/swe-book/html/ch21.html), Software Engineering at Google, 2020. What a dependency costs over the years.
- [package-lock.json](https://docs.npmjs.com/cli/configuring-npm/package-lock-json), npm. Why a lockfile belongs in the repository.
