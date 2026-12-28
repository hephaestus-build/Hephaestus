#### 🔴 Do not repair the input `previous` in your own practice scripts

- **When:** before the window
- **Action:** Nothing to repair. This release replaces practice scripts with workflows. Follow **Replace practice scripts that a workspace wrote or changed** instead.

A practice no longer gets its earlier result on the same work, so `previous` is gone.
The upgrade stops each practice that has its own script, also one that reads `previous`.
The practices that Hephaestus ships do not read it.
