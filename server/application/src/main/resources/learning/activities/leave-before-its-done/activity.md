---
name: Leave before it’s done
summary: Open a screen, go back while its request is running, and find out what happens to the request and to its result.
done-when: You know what happened to the request after you left, and whether its result can show up in the wrong place.
minutes: 25
---

1. Choose a screen that loads something. Let your test server wait five seconds before it answers.
2. Print one line right before the request, one after it, and one where an error is caught.
3. Open the screen, wait for the first line, and go back. Which lines follow?
4. Open it, go back and open another item. Does the first result show up there?
5. Note both answers. If the request goes on without a reason, tie it to the view with `.task` or `.task(id:)`. Then repeat steps 3 and 4.
6. Take out the lines, and the wait on the server.

Put the wait on the server, and not into the app.
If the view cancels the work, `Task.sleep` ends at once, and the real request never starts.

A canceled request ends with an error, for example `URLError.cancelled`.
Treat it as a normal ending, without a message. The person left on purpose.
