---
name: Say no to your own app
summary: Meet your app’s question for the photos or the location as a new user would, and refuse it.
done-when: You saw when and why the app asks, refused, and noted whether you could still go on.
minutes: 15
---

1. In Xcode, choose a simulator that you use only for tests. Install your app on it.
2. Let your app ask again as if for the first time. Replace both names in this command first:

   ```sh
   xcrun simctl privacy SIMULATOR-ID reset all com.example.your-app
   ```

   `xcrun simctl list devices booted` shows the ID of the simulator.
3. Use the app like someone who has never seen it. At which moment does it ask?
4. Read the question. Does it say what you get, or only that the app wants something?
5. Say no. What happens on the screen now?
6. Try to reach your goal in another way, or to leave the feature. Note where you got stuck.

Don’t leave out the last name in the command. Without it, all apps on the simulator lose their permissions.

While you’re there, say yes, then take the access away in Settings. Does the app notice?
