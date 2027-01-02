---
name: Update the docs your change makes wrong
summary: When you change how something works, correct the pages that still describe the old way.
---

## Why it helps

People believe what’s written down.
If the page says “3 retries” and the code does 5, someone will plan with 3.
After two such surprises they stop reading the docs, also the parts that are right.

You’re the one person who knows right now what has changed.

## How to do it

1. Before you ask for a review, search the docs for the old name, the old value and the old steps.
2. Open the pages that the issue or your description links to. Your change may make them wrong.
3. Correct the sentence. Don’t add “Update: now 5” below it.
4. If you removed something, remove its instructions too.
5. If the page lives in another tool, such as a wiki, say in your description that you changed it.

## An example

Your change sets `retries=5`.

![A change sets retries=5, but its linked wiki says “Retries: 3”, so the wiki disagrees and teammates are misled. When the wiki says “Retries: 5”, it agrees and teammates can trust it.](visual.svg)

**Says it, doesn’t do it**

> Raise the retries to 5. The docs need an update at some point.

**Brings them along**

> Raise the retries to 5. The page “Uploads” in the wiki now says 5 as well.

“At some point” is nobody’s task, so it’s easy to forget.
The correction itself takes a minute while the page is open.

## When it fits

Use it when a page describes something that you changed.

If your change makes no page wrong, there’s nothing to do.
If a page is wrong in ten other places too, fix what your change affects and open an issue for the rest.
If you aren’t allowed to edit it, tell its owner.

## Learn more

- [Documentation best practices](https://google.github.io/styleguide/docguide/best_practices.html), Google. Change the docs together with the code, and delete what’s dead.
- [Detecting outdated code element references in software repository documentation](https://doi.org/10.1007/s10664-023-10397-6), Tan, Wagner and Treude, 2024. In 82% of 800 popular GitHub projects, the docs at some point named code that no longer existed.
