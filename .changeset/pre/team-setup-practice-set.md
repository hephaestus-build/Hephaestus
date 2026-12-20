---
"hephaestus": minor
---

Workspace owners and admins can offer a team up to 20 practices for one review. All practices must review the same kind of team work, and Hephaestus must review each of them.

The review setup offer API now uses `practiceIds` in place of `practiceId` in the request and response. If you use this API, update your client to send and read a list, even for one practice. A request with `practiceId` is refused and changes nothing.
