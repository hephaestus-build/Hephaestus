/** The private replay binding is confined to disposable synthetic fixtures. */
export function replayEngine(
	source: string,
	namespace: "capacity-bench-turn-roll" | "capacity-bench-20261030",
) {
	const provider = /\(name="provider",network=.*\),/gu;
	if (source.match(provider)?.length !== 1) {
		throw new Error("Expected one public workerd provider");
	}
	return source.replaceAll(
		provider,
		`(name="provider",external=(address="replay.${namespace}.svc.cluster.local:8080",http=())),`,
	);
}
