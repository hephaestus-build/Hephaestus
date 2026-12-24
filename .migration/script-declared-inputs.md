#### 🔴 Remove the input `previous` from your own practice scripts

- **When:** before the window
- **Action:** Remove each use of `previous` from the practice scripts that you added to the instance catalog, and ask each workspace admin to do the same for theirs. Do nothing if there are none.

After the upgrade, a script that reads `previous` finds `undefined`.
The practices that Hephaestus ships do not read it.
