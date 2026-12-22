---
"hephaestus": patch
---

A scan no longer reports that something is missing from the rest of the repository.
A scan reads files but cannot search them, so an observation such as "no other file handles this failure" had no evidence behind it.
Hephaestus now asks the review to remove such a sentence, and withholds the observation if it stays.
