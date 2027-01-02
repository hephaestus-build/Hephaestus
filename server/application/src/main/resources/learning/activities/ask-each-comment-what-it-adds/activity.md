---
name: Ask each comment what it adds
summary: Go through the comments in your current change, and then find the decision that needs one most.
done-when: Each comment that’s left tells something the code doesn’t, and the decision that’s hardest to see has its reason.
minutes: 10
---

1. Go through the comments in your current change. For each, read the code without it.
2. Does the code say the same? Then delete the comment, or give something a clearer name.
3. Delete the code that you commented out, and your notes to yourself.
4. Now read only the code. Which decision would be hard to explain from it?
5. Write the reason there. Say what would have to change before the line can go.

Comments that explain how to call a function can stay. They’re for people who never open it.
