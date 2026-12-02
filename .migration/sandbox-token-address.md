#### 🔴 Stop every role before the gateway binds sandbox addresses

- **When:** in the window
- **Action:** Scale every server role to zero, then start the new release.

The new gateway records the sandbox address on its first call. The upgrade retires sandboxes that already called the gateway. The reaper deletes their claims.
