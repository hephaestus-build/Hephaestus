---
name: Take one right away
summary: In a test setup, take one permission from a token, a role or a job, and see what still works.
done-when: You wrote down what worked with and without the permission, or which check you’re asking the owner to do.
minutes: 30
---

Do this only in a test setup that you’re allowed to change.

1. Choose something that has access: a token, a database role, a build job, or an app on a phone.
2. List what it may do. Next to each permission, write which operation uses it.
3. Pick one that nothing seems to use. Run the operations you know, and note that they work.
4. Take the permission away, and run the same operations again.
5. If something is refused, read exactly what was missing. Now you know what the permission is for.
6. Put it back, and write down both results.

If nothing was refused, suggest the change to the owner in a review.
Name what you didn’t run, such as a job that starts once a month.

If you have no test setup, give the owner your list from step 2 and the check that you’d do.
