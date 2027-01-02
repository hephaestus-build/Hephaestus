---
name: Write a phrase above each block
summary: Take a long function that you have to change anyway, and let your own words show you where to split it.
done-when: The function reads like a short list of steps, and the tests still pass.
minutes: 25
---

1. Choose a function that you have to read for your current work. Make sure that a test runs it. If there’s none, write a small one.
2. Above each block, write a short phrase that says what it’s for.
3. Find the block whose phrase fits least with the name of the function.
4. Move it into a function of its own, and turn your phrase into the name.
5. Run the tests. Then look for the next block, or stop.
6. Delete the phrases that are left.

Stop when you can’t find a name that’s clearer than the code. That block is fine where it is.

Commit this on its own, before you change what the function does.
