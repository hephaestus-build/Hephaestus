---
"hephaestus": minor
---

Hephaestus reads the work of each connected tool in the same way. An item has parts, such as its text, a comment, a changed file or a design frame. A read names the item, the type of the part, the key of the part and the version, and the answer is a list of parts. Thus, a review, a question and a practice get the same comment or file under the same name in GitHub, GitLab, Slack, Outline and Figma. **Authors of Workflows:** a read takes `partType` and `partKey` in place of `part` and `member`, and each part type has one name in all tools, for example `comment` and `changed_file`. Change a Workflow that uses the old names before you run it again.
