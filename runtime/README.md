# Review runtime

Run `node --test runtime/test/workerd.ts` from the repository root after the workspace install.
The test builds the workers. It uses synthetic data and starts local services on ports that the operating system assigns.
It checks the Java protocol with a test server. It does not need a database or model credentials.

## Processes and storage

The engine accepts authenticated requests on port 8787. Java accepts callbacks on port 8098.
Only Java can accept a result. A progress event does not confirm result acceptance or delivery.

The executor listens on the loopback interface on port 8790.
It starts a workerd process for each connection and passes no environment variables to that process.
The worker loader gives the workflow a kit and denies outbound requests.
Linux enforces the CPU limit with `prlimit`. The macOS test starts the loader directly.

The chart uses one replica and the workerd cluster bucket for durable state.
The `/state` volume is local to the pod. Use a separate bucket and access keys for the evidence that Java owns.
The chart maps the secret keys in [the runtime template](../deploy/chart/hephaestus/templates/runtime.yaml) to the engine.
Use the same service token of at least 32 characters for Java and the engine.

## Model bindings

Set `HEPHAESTUS_RUNTIME_MODEL_BINDINGS` to a JSON object in the deployment secret.
Use the binding ID as the key for an instance model, such as `instance:17`.
For a workspace model, prefix the binding ID with the workspace ID and a slash, such as `17/workspace:11`.
Each value has the upstream `model`, an HTTPS `url` for chat completions and an optional bearer `key`.
The engine checks the model digest against the grant before dispatch.

If the engine reports `UNCERTAIN`, keep the reservation. Check the provider receipt for that attempt before reconciliation.
A repeated dispatch cannot authorize a second purchase.
If it reports `MODEL_UNBOUND`, check the workspace prefix, binding ID and upstream model against the Java configuration.

## Convert stored workflows during the upgrade

Stop the servers, workers and other database writers. Back up the database.
Apply the schema migration first. Keep the system stopped until conversion is complete.

Use a separate job with the runtime image. Override its entrypoint with `node` for this job only.
Use a direct or session-pooled PostgreSQL connection. Transaction pooling can lose the migration lock.
Set `PGHOST`, `PGPORT`, `PGDATABASE` and `PGUSER` for the application role.
Mount the PostgreSQL password file and set `PGPASSFILE` to its path.
Keep the credentials out of the command and the running engine.

Run these commands in the image. The first checks the 15 source packages and their compiled JavaScript without a database.
The second reads all workspaces in one read-only transaction.

```sh
node /app/dist/converter/convert.mjs --check-release
node /app/dist/converter/convert.mjs --inspect
```

Record the JSON report and check the counts before you write.
`originals` counts stored versions. `successors` includes the default when a practice needs it.
`pins` counts selected practice versions, including the `drafts` subset.
`refusals` counts read-only versions by reason, retired scripts and conflicting active or draft selections.
A refused version keeps its source. The converter does not run the source or substitute the default.

Set `DIGEST` to the `digest` from the report. Use the same image and database.

```sh
node /app/dist/converter/convert.mjs --apply "$DIGEST"
```

The job takes the migration and practice catalog locks, checks the inspection again and commits one workspace at a time.
It verifies the saved packages, selections and refusal records before it skips a completed workspace.
A successful run returns the same digest and `pending` equal to zero.

If the command fails, keep the system stopped. Check database access, the schema and lock holders.
Run `--inspect` again. If the digest is unchanged, repeat `--apply` with that digest.
If the digest changed, investigate the change before approving another inspection.
If a workspace has incomplete or inconsistent output, restore the backup before you retry.
