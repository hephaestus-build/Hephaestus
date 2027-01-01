---
name: Include tests with the change
summary: When you add or change behavior, add a test in the same change that would fail if the behavior broke.
---

## Why it helps

Today you know that it works, because you just tried it.
Next month someone changes a line nearby, and nobody tries it again.
A test does, every time.

It’s also the cheapest moment.
You have the cases in your head now. Later, you or someone else would have to work them out again.

## How to do it

1. Ask what would annoy someone if it stopped working. Start with a test for that.
2. Make the test use the code the way a caller would, and check the result.
3. Add the case that’s most likely to go wrong: empty, missing, not allowed.
4. Break the code on purpose for a moment. If the test still passes, it isn’t testing what you think.
5. For a bug, write the test first and watch it fail. Then fix the bug and watch it pass.

![Three steps for a bug fix follow in order. First you write the test, and it shows the bug. Then you fix the code in the same change. Last, you run the test again, and it confirms the fix.](fix-order.svg)

## An example

A change refuses sign-in for a wrong password.

**Runs the code, notices nothing**

```ts
test("sign in", async () => {
  await signIn("ada", "wrong");
});
```

**Notices when it breaks**

```ts
test("rejects a wrong password", async () => {
  const result = await signIn("ada", "wrong");
  expect(result.status).toBe("rejected");
});
```

The first test passes even if everybody gets in, because it never looks at the result.
The second fails on that day, and its name says what broke.

## When it fits

Use it when your change makes the program behave differently, or fixes a bug.
If the project has no tests yet, one small test is a good start.

Renaming, formatting and text changes don’t need new tests.
For a quick experiment that you’ll throw away, trying it by hand is enough.

## Learn more

- [Self-testing code](https://martinfowler.com/bliki/SelfTestingCode.html), Martin Fowler, 2014. What changes when you can trust your tests.
- [Testing overview](https://abseil.io/resources/swe-book/html/ch11.html), Software Engineering at Google, 2020. Why automated tests pay off, and what good ones look like.
