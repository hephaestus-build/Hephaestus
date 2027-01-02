---
name: Catch the bug before you fix it
summary: Write a test that fails for the reason that was reported, before you repair anything.
done-when: The test failed for the reported reason, and you know which result will show that the bug is fixed.
minutes: 25
---

1. Choose a small bug that you can already repeat. Repeat it by hand once.
2. Write a test with the same input and the result that people should get.
3. Run it. Read why it fails. It has to fail because of the bug, and not because of a typo or missing data.
4. If it passes, compare the setup, the input and the expected result with the report. Something is different.
5. When you fix the bug, run the test again, and commit both together.

The fix can take longer than this activity. The failing test is what counts here.

If you already fixed it, change the repaired line back for a moment and run the test.
It should fail. Then put the fix back.
