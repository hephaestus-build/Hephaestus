---
name: Tell people when something they rely on changes
summary: When you change something that other people’s code or work depends on, say what moved and what they have to do.
---

## Why it helps

You know who calls your function in your own project.
You don’t know who else does.
They find out when their program breaks, and then they search for hours for something you could have told them in one line.

People who get a warning can plan. They’ll also trust your next update.

## How to do it

1. Ask who uses what you’re changing: another team, another program, people with a script.
2. Look beyond functions. Endpoints, file formats, settings, error codes and defaults are promises as well.
3. Name exactly what moved: the field, the route, the default value.
4. Say what to do now, with the old and the new way next to each other.
5. Put it where they look, such as the changelog and the reference, in the same change.

## An example

**Leaves them searching**

> - Improved the user API

**Gets them through the update**

> - `getUser(id)` is now `fetchUser(id)` and returns a promise. Replace `getUser(id)` with `await fetchUser(id)`.

Someone whose build just broke will search the changelog for `getUser`.
In the second version they find it, and they can copy the fix.

## When it fits

Use it when someone outside the change could notice the difference, even if it’s only a new default.

Code that only your own project uses doesn’t need it, if the same change updates every caller.
If you can, keep the old way working for a while and say until when.

## Learn more

- [Keep a changelog](https://keepachangelog.com/en/1.1.0/), Olivier Lacan. How to write a changelog for people.
- [Semantic versioning](https://semver.org/), Tom Preston-Werner. How a version number can announce a breaking change.
- [How to break an API](https://www.cs.cmu.edu/~ckaestne/pdf/fse16.pdf), Bogart and others, 2016. How three communities share the cost of a breaking change.
