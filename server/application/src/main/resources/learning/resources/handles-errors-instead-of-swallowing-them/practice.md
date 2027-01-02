---
name: Handle errors instead of swallowing them
summary: When something fails, recover from it, pass it on or record it, so that someone who can act finds out.
---

## Why it helps

A failure that nobody sees doesn’t go away.
It comes back later as an empty list, lost work or a puzzled message from a user, far from its cause.
Then somebody has to search for it without a trace.

When the failure shows up where it happens, the person using the app can react.
Your team can find the cause while it’s still easy to find.

## How to do it

1. Ask what this code can do about the failure. If it can really recover, for example with a second try, do that here.
2. If it can’t, pass the error to the caller. Say what you were trying to do, and keep the original error as the cause.
3. Where no caller is left, tell the person what didn’t work and record the details for your team.
4. Catch the failures you expect, by name. A catch for everything also hides mistakes in your own code.
5. If a failure really doesn’t matter, write down why: “The file may already be gone.”

Watch for the quiet forms in your language.
Examples are an empty `catch`, `try?` in Swift, `_` in place of an error in Go, and a JavaScript promise that nothing waits for.

## An example

![When a call fails and an empty catch ignores the error, nobody learns of it. When the code throws SaveError(e), the caller can show the error.](visual.svg)

**The failure disappears**

```ts
try {
  await saveProfile(profile);
} catch {}
showMessage("Profile saved");
```

**The failure reaches someone**

```ts
try {
  await saveProfile(profile);
} catch (error) {
  log.error("Could not save the profile", { profileId: profile.id, error });
  showMessage("Couldn’t save your profile. Try again.");
  return;
}
showMessage("Profile saved");
```

In the first version, people read “Profile saved” and close the page. Their changes are gone, and nothing tells you so.
In the second, they can try again, and the log says which profile failed and why.

This code talks to the person directly, so it handles the error itself.
Deeper in the program, passing the error on is often enough.
If every layer logs it too, one failure looks like five.

## When it fits

Use it wherever your code calls something that can fail, such as a network, a file, a database or a parser.

Some endings only look like failures:

- You canceled the work yourself, for example because the person typed a new search. It can end quietly.
- The work is a nice extra, such as usage statistics. Record the failure and let the main task go on.
- “Nothing found” is often a normal answer. Return it as one.

## Learn more

- [Simple testing can prevent most critical failures](https://www.usenix.org/conference/osdi14/technical-sessions/presentation/yuan), Yuan and others, 2014. In five distributed systems, 92% of the catastrophic failures they studied came from wrong handling of reported errors.
- [Caught exceptions: not ignored](https://google.github.io/styleguide/javaguide.html#s6.2-caught-exceptions), Google Java Style Guide. A short rule, with an example of a catch that is fine to leave without action.
- [Handle errors](https://go.dev/wiki/CodeReviewComments#handle-errors), the Go project. The same idea in a language that returns errors as values.
