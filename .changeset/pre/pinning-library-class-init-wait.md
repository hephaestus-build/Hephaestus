---
---

No user-facing effect: the server test tier no longer fails on a short wait for another thread to initialize a library class, such as a first concurrent async dispatch in Tomcat. The shipped server does not change.
