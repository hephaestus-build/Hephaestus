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
By default, the engine sends text only.
For a model that accepts images, set `imageTokens` to the provider's maximum charge in input tokens for one image.
The engine reserves the largest applicable maximum before dispatch.
It opens the image again and checks its digest. It sends up to 5 MiB of PNG or JPEG data per request.
If the model cannot read an image, the prompt tells it to report the gap.

If the engine reports `UNCERTAIN`, keep the reservation. Check the provider receipt for that attempt before reconciliation.
A repeated dispatch cannot authorize a second purchase.
If it reports `MODEL_UNBOUND`, check the workspace prefix, binding ID and upstream model against the Java configuration.
