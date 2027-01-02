---
name: Corner a test that fails only sometimes
summary: Count how often it fails with and without one suspected cause, and let the difference lead you.
done-when: You can make the test fail, or you have the counts of two setups and know what you’ll check next.
minutes: 30
---

1. Choose a test that someone has run a second time “because it does that”.
2. Run it alone, as often as you can in five minutes. Many test tools have an option to repeat a test. Note the runs and the failures.
3. Run it together with the tests around it, and count again. If your tool can change the order, try that too.
4. Choose one suspect:
   - It fails alone: time, random values, or a wait that’s too short.
   - It fails only with others: data that another test leaves behind.
   - It fails only on the build server: a slower machine, another time zone, or the network.
5. Change only this one, for example by setting a fixed time. Run it as often as before, and compare the counts.
6. Write the setups and the counts into an issue, with what you’d try next.

Twenty runs without a failure don’t prove that it’s gone.
