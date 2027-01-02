---
name: Lose a commit and get it back
summary: Throw away a commit on purpose in a folder made for it, and learn how Git brings it back.
done-when: In a second folder, you lost a commit and saw its text again, without looking at these steps.
minutes: 15
---

1. Open a terminal away from your real work, and make a new folder:

   ```sh
   git init lost-and-found
   cd lost-and-found
   ```

2. Make two commits:

   ```sh
   echo "first line" > notes.txt
   git add notes.txt
   git commit -m "Start the notes"
   echo "second line" >> notes.txt
   git commit -am "Add a second line"
   ```

3. Throw the last commit away with `git reset --hard HEAD~1`. Open `notes.txt`: the second line is gone.
4. Run `git reflog`. It lists where you’ve been. Find the line that ends with “Add a second line”, and copy the number at its start.
5. Give this commit a name again: `git branch rescued` followed by the number.
6. Run `git show rescued:notes.txt`. Both lines are there.
7. Do it once more in another new folder, this time from memory.

If Git asks who you are at the first commit, run the two `git config` commands that it shows, with your own name and address.

Git keeps such commits for some weeks.
What you never committed isn’t in the list.

Before you rework real commits, make a branch first: `git branch before-cleanup`.
If something goes wrong, your old state has a name.
