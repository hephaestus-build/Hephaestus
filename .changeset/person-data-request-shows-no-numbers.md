---
"hephaestus": minor
---

**Organization administration → People → Data requests** lists every store that an erasure covers, and shows for each one whether the erasure is done with it. It no longer shows numbers of rows. The page now shows the name and the login of the person, so that you can check the ID before an erasure. If a preview matches nobody, the page now says **No data found**, so you can correct a typing error in an identity. In the API, `stores` and `dataFound` replace `counts` and `completed` in a person-data request, so an API client that reads the old fields must change. The records for an admin’s own access request list the erasures that they approved, without numbers of rows.
