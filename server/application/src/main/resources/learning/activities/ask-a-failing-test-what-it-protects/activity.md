---
name: Ask a failing test what it protects
summary: The next time a test fails during your work, find out whether you caused it and why the test is there, before you touch it.
done-when: You can say what the test protects and whether your change made it fail, or which check will tell you.
minutes: 15
---

1. Leave the test as it is for now. Finish this sentence: “This test makes sure that …”.
2. If the name and the code don’t tell you, run `git log -p` with the path of the file. Its history may explain why someone added the test.
3. Note how the test fails, and commit your work. Then set the code you changed back to where your branch started, and leave the test as it is. If your main branch is called `main`, do this for each file:

   ```sh
   git restore --source=$(git merge-base main HEAD) -- path/to/file
   ```

4. Run the test again with the same setup, and note how it ends now. Bring your code back with `git restore -- path/to/file`.
5. Compare the two notes. If it failed both times, was it in the same way? If it failed only with your change, decide which one you have:
   - The code is wrong. The code needs the repair.
   - The behavior changed on purpose. The test needs an update, and stays as strict as before.
   - The behavior is gone. The test can go too.
6. If you’ll change or delete the test, put your sentence and the reason into the description.

If you can’t explain the difference yet, write down the next thing that you’ll check.
