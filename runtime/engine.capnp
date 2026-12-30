using Workerd = import "/workerd.capnp";
const flow :Workerd.ServiceDesignator = (name="workflows",entrypoint="WorkflowBinding",props=(json="{\"workflow\":\"review\"}"));
const config :Workerd.Config = (
 sockets=[(name="h",address="*:8787",http=(),service="app")],
 services=[
  (name="do-storage",disk=(writable=true,path="/state")),
  (name="java",external=(address="127.0.0.1:8098",http=())),
  (name="executor",external=(address="127.0.0.1:8790",http=())),
  (name="provider",network=(allow=import "model-networks.capnp".allowed,tlsOptions=(trustBrowserCas=true))),
  (name="app",worker=(modules=[(name="engine.js",esModule=embed "engine.js")],
   compatibilityDate="2026-12-01",compatibilityFlags=["experimental"],
   globalOutbound="java",
   durableObjectNamespaces=[(className="Run",uniqueKey="run",enableSql=true),(className="Session",uniqueKey="session",enableSql=true),(className="Calibration",uniqueKey="calibration",enableSql=true)],durableObjectStorage=(localDisk="do-storage"),
   bindings=[
    (name="JAVA",service="java"),(name="EXECUTOR",service="executor"),
    (name="PROVIDER",service="provider"),(name="MODELS",fromEnvironment="MODEL_BINDINGS"),
    (name="TOKEN",fromEnvironment="HEPHAESTUS_RUNTIME_TOKEN"),
    (name="RUN",durableObjectNamespace="Run"),(name="SESSION",durableObjectNamespace="Session"),(name="CALIBRATION",durableObjectNamespace="Calibration"),
    (name="INSTANCES",durableObjectNamespace=(className="miniflare-workflows-review")),
    (name="FLOW",wrapped=(moduleName="cloudflare-internal:workflows-api",innerBindings=[(name="fetcher",service= .flow)]))
   ],
   workflowsEngine=(actorClass=(name="workflows",entrypoint="Engine"),workflows=[(className="Review",name="review",bindingService= .flow)]))),
  (name="workflows",worker=(modules=[(name="workflows.js",bundled="/workerd/workflows.js")],compatibilityDate="2026-12-01",
   bindings=[(name="workflow:review",durableObjectNamespace=(className="miniflare-workflows-review",serviceName="app")),(name="WORKFLOWS",json="{\"review\":{}}")],
   durableObjectStorage=(localDisk="do-storage")))
 ]);
