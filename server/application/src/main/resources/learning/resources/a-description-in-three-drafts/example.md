---
name: A description in three drafts
summary: The same change, described three times. See what each draft adds, and what a reviewer can do with it.
---

A music school has an app in which parents book lessons.
Someone changed how the app handles a lesson that two people want at the same time.

## First draft

> **Update booking**
>
> Changed `BookingService` and added a check.

## Before you read on

You’re the reviewer.
Write down two questions that you’d have to ask before you could start.

## Second draft

> **Refuse a second booking of the same lesson**
>
> `BookingService` now checks whether the lesson is still free before it saves.

Now you know what the change does.
You still don’t know why someone wanted it, or how bad the problem is.

## Third draft

> **Refuse a second booking of the same lesson**
>
> Two families could book the same lesson if they pressed “Book” within a second. It happened four times in May, and the office had to call them.
>
> The second family now sees that the lesson is taken, with the next free ones below.
>
> Each booking now locks the lesson before it checks whether it’s free. To try it, book the same free lesson from two sessions at once. Only one should succeed.
>
> I didn’t change lessons that are already booked twice.

## What each part is for

| Part | What a reviewer can do with it |
| --- | --- |
| The problem and how often it happens | Judge whether the solution is worth its price |
| What families see now | Try it, and ask whether that’s what the office wanted |
| How it works and how to try it | Go straight to the lock, and see it work |
| What didn’t change | Stop looking for it |

## Your turn

- Which sentence of the third draft could you leave out if the issue already said it?
- Take your last description. Which row of the table is missing?
