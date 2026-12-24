---
"hephaestus": minor
---

You can no longer share a question of your conversation with an instance admin, and no admin can open one that was shared earlier. **Share with support**, **Support shares** in User settings and the admin console's **Support shares** page are gone, with their API routes. If you need help, describe the problem to your admin, and copy only the text that you want them to read. Hephaestus deletes each earlier share 90 days after it ended. Until then, an access request still gives you your own shares, with how often the admin read them.

Behind the `PAGE_TOOLS` feature flag, which stays off, **Attach this page** is gone from the message box, and Hephaestus will not fill in a page. The tools of the page for a browser assistant stay behind the same flag.
