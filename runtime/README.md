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

## Model calls

An admin saves the address, the key and the models of a provider in the app. The engine has no copy of them.

The engine first reserves a call. The reservation gives the output limit of the model, and says if it accepts a named answer tool and images.
The engine then asks for the dispatch. Java checks the assignment, the budget and the address again.
Only then does it answer `send`, with the address, the upstream model and the key. A repeated dispatch gets `reconcile` and no key.

Never store, log or return this answer. Each engine test fails if its key is in a store or in the output of the engine.
The engine opens an image again and checks its digest. It sends up to 5 MiB of PNG or JPEG data per request.
If the model cannot read an image, the prompt tells it to report the gap.

If the engine reports `UNCERTAIN`, keep the reservation. Check the provider receipt for that attempt before reconciliation.
A repeated dispatch cannot authorize a second purchase.
If it reports `MODEL_UNBOUND`, Java refused the call. Check the assignment and the address of the provider in the app.
