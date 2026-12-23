#### 🔴 Set shared call pools and pool limits as you want them

- **When:** before the window
- **Action:** Find each call pool that is shared or has a limit that an admin set, and change or delete it while the previous release still runs.

This release has no API call that changes a call pool. Only a call to the API could create or change one, so most installations have none.

List them in the application database:

```sql
SELECT id, slug, dedicated, max_concurrent_calls, requests_per_minute, tokens_per_minute,
       input_tokens_per_minute, output_tokens_per_minute, tokens_per_call
FROM llm_call_pool
WHERE NOT dedicated
   OR max_concurrent_calls IS NOT NULL
   OR requests_per_minute IS NOT NULL
   OR tokens_per_minute IS NOT NULL
   OR input_tokens_per_minute IS NOT NULL
   OR output_tokens_per_minute IS NOT NULL
   OR tokens_per_call IS NOT NULL;
```

If the list is empty, you have nothing to do.
Otherwise, an instance admin decides for each pool.
Keep it if its models and limits still fit your provider.
To remove a shared pool, send `DELETE /api/admin/llm/call-pools/{id}` to the previous release. Each of its models then gets a pool of its own.
To change a limit, send `PUT /api/admin/llm/call-pools/{id}` with the slug, the display name and the limits to keep.
