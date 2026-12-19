---
"hephaestus": patch
---

When you ask Hephaestus a question, the answer now names other people's work only from repositories that it can confirm you may read. This covers review requests, issues that others assigned to you, related issues and pull requests, reviews and comments that you wrote on other people's work, and the code that Hephaestus loads. A repository counts when it is public, or when a recent, complete list of its members gives you a role that can read code. On GitLab, that is Reporter or higher, and access only through an invited group does not count yet.

Your own pull requests, merge requests, issues and commits stay in answers as before, with their reviews and checks. This includes your own work in a repository that you can no longer read, as long as you are a member of the workspace.

After a change to anyone's access to a private repository, Hephaestus needs the next complete list. Until then, an answer can miss a review request there. Hephaestus then says that it found none in the repositories that it can see for you, not that nothing waits for you. It also no longer says that you gave no reviews this week or that your week was steady.
