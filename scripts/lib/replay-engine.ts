/** The engine, with the one service that reaches model providers pointed at `address`, a stand-in without TLS. */
export function engineWithProvider(source: string, address: string): string {
	const provider = /\(name="provider",network=.*\),/gu;
	if (source.match(provider)?.length !== 1) {
		throw new Error("Expected one public workerd provider");
	}
	return source.replaceAll(provider, `(name="provider",external=(address="${address}",http=())),`);
}

/** The private replay binding is confined to disposable synthetic fixtures. */
export function replayEngine(
	source: string,
	namespace: "capacity-bench-turn-roll" | "capacity-bench-20261030",
) {
	return engineWithProvider(source, `replay.${namespace}.svc.cluster.local:8080`);
}
