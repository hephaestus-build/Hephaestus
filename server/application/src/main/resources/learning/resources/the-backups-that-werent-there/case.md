---
name: The backups that weren’t there
summary: In 2017, GitLab lost data and found its daily database backups missing. The alerts about them had never arrived.
---

## What happened

On January 31, 2017, an engineer at GitLab tried to repair a copy of the database late in the evening.
By mistake, the data of the main database was deleted.

The team looked for the daily backup.
The storage for it was empty.

The backup job had been running with a version of its tool that didn’t fit the database.
So it stopped with an error each time.
The system did send an email about every failure, but the mail server rejected those emails.
Nobody knew.

GitLab restored a copy of the database that an engineer had made about six hours earlier, for something else.
Newer changes in the database were lost. GitLab estimates about 5,000 projects, 5,000 comments and 700 new user accounts.
The code and the wikis are stored separately. They couldn’t be reached for a while, and nothing in them was lost.

## Stop and think

- The job noticed its failure and reported it. At which point did the message get lost?
- Who would have been able to act, and what would have reached them?
- What sign would show you that a job didn’t run, if the job itself can’t tell you?

## What you can take from it

Reporting a failure is only half of the way.
It counts when it reaches someone.

For jobs that run alone, watch for success as well.
“The last backup is two days old” is a message that works even when the job is silent.
And a backup is proven on the day someone restores it.

GitLab asked why nobody tested the backups. Its answer was that nobody was responsible for them.

## Read more

[Postmortem of database outage of January 31](https://about.gitlab.com/blog/postmortem-of-database-outage-of-january-31/), GitLab, 2017. An open account with every step, also the ones that went wrong.
