using Workerd = import "/workerd.capnp";
const config :Workerd.Config = (
 sockets=[(name="h",http=(),service="loader")],
 services=[(name="loader",worker=(
  modules=[(name="loader.js",esModule=embed "loader.js")],
  compatibilityDate="2026-12-01",compatibilityFlags=["rpc","experimental"],
  bindings=[(name="PRELUDE",text=embed "author.js"),(name="LOADER",workerLoader=(limits=(memoryMb=128)))]
 ))]);
