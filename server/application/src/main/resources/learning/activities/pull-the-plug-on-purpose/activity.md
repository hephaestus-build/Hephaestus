---
name: Pull the plug on purpose
summary: Make one call in your current work fail, and watch who finds out.
done-when: You know whether the person and the log were told, or noted the first place where the failure gets lost.
minutes: 20
---

1. On your own computer, pick one call that can fail: a request, a file, or a query.
2. Say what should happen if it fails. What should the person see, and what should your team find?
3. Make it fail. Turn off the network, use a wrong address, or throw an error in that line.
4. Do the task that needs this call. What do you see? Does anything claim that it worked?
5. Look at the log. Could you find the place from there?
6. If the failure gets lost, note the first place where that happens. That’s where the repair belongs.
7. Put back what you broke, and do the task again.

If the app behaves as you said in step 2, try a slow answer instead of none.
Waiting forever is a failure too.
