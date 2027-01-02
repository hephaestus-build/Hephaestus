---
name: Where would you look first?
summary: A change with six files and a reviewer with 15 minutes. Choose your own order, then compare it.
---

A change in a library app has this description:

> Members can delete their account. Their open loans stay visible for the staff.

| File | Lines changed |
| --- | --- |
| `account-page.css` | 84 |
| `AccountPage.tsx` | 41 |
| `deleteAccount.ts` | 23 |
| `deleteAccount.test.ts` | 37 |
| `messages.json` | 12 |
| `package-lock.json` | 310 |

## Before you read on

You have 15 minutes.
Write down which file you’d open first, and which question you’d like it to answer.

## One way to do it

1. **What would hurt most?** Deleting can’t be undone. The worst cases are deleting someone else’s account, and losing the loans.
2. **Where would that happen?** In `deleteAccount.ts`, although it’s one of the smallest files.
3. **Which cases to follow?** A member who deletes their own account. Then someone who sends the number of another member.
4. **What does the test say?** Look in `deleteAccount.test.ts` for the second case. If you can’t find it, ask where the team checks whose account gets deleted.
5. **What’s odd?** The description mentions no new package, but the lockfile changed. Ask why.

The stylesheet has the most lines that a person wrote.
A mistake in it would be visible to everyone, and quick to repair.

## What the review could say

> I checked who can delete: the account comes from the session, and not from the request. Loans stay, there’s a test for it.
> One question: why did the lockfile change?
> I only skimmed the styling.

## Your turn

- Would your order change if the description said “The staff can delete accounts”?
- Take the list of files of a change that waits for you. Where would a mistake hurt most?
