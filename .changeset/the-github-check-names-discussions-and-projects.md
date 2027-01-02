---
"hephaestus": patch
---

The check of a GitHub connection now names read access to Discussions and to organization Projects if an installation has not granted it. Before, the check called such an installation complete, although Discussions or Projects stayed empty.

An installation that exists today shows as incomplete until its owner accepts the new permissions on GitHub. Nothing stops in the meantime: the installation keeps its access, and only Discussions and Projects stay empty.

For a classic token, the check now also names the scope `read:project`. Without it, only organization Projects stay empty.
