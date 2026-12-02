---
"hephaestus": patch
---

Two workspaces or two team projects can no longer show names that look the same but differ by a hidden character. A workspace display name and a team project name must now contain a visible character. Hephaestus refuses such a name if it contains a direction override, a zero-width or other hidden formatting character, a control character, a line break, or a letter that shows as a blank space, such as the Hangul filler. An emoji joined from several emoji stays allowed, and so does a joiner or non-joiner between letters in Arabic (also for Persian), Syriac, N'Ko, Mongolian, Adlam and the Indic scripts, where it changes how the letters join. The workspace creation form marks such a display name before it sends the request, and sends the name without the spaces around it. Product feedback text now also removes every hidden formatting character, not only the most common ones.
