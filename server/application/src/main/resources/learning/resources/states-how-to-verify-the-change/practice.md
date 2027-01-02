---
name: State how to verify the change
summary: Tell your reviewer where to start, what to do and what they’ll see when the change works.
---

## Why it helps

You’ve tried your change many times and know exactly where to look.
Your reviewer starts from zero.
If they first have to work out how to see the effect, the review waits, or it stays with reading the code.

Writing the check down also tests you.
If you can’t describe what somebody would see, the change may not be finished.

## How to do it

1. Pick the main effect, the one your title promises.
2. Say where to start: a screen, a command or a named test.
3. Say what to do there.
4. Say what they’ll see when it works.
5. If it needs an account, a device or test data, say how to get it.

Try your own steps once before you send them.

## An example

**Leaves the work to the reviewer**

> Fixed the login flow. Tested locally.

**Gets checked in minutes**

> Open the login page and enter a wrong password.
> The form now says that the password is wrong. Before, the page stayed blank.

“Tested locally” tells the reviewer that you looked, but not at what.
The second text lets them see the same thing with their own eyes.
It also says how things looked before, so they’ll recognize the old problem.

## When it fits

Use it when the change does something that a person can see or run.
One sentence can be enough: “The settings page now has a switch for dark mode.”

If nothing should look different, say that, and name what shows it: “No change in behavior. The existing tests cover it.”
A corrected typo needs no steps.

## Learn more

- [Test plans](https://secure.phabricator.com/book/phabricator/article/differential_test_plans/), Phabricator. What a useful test plan holds, for people who are new to the change.
- [Merge request workflow](https://docs.gitlab.com/development/contributing/merge_request_workflow/), GitLab. How one large project asks for the steps that a reviewer needs.
