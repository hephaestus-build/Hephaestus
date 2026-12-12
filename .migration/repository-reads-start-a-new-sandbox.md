#### 🔴 Stop every role before an answer that read a repository gets a new sandbox

- **When:** in the window
- **Action:** Scale every server role to zero, then start the new release.

An answer that loads a repository or reads one of its issues or pull requests marks its sandbox, and the next answer gets a new sandbox. A server of the previous release does not read the mark. If both run at once, the older server could give the next answer the marked sandbox.
