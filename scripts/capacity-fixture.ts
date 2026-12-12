/** Render the isolated replay provider. Applying and deleting it remain explicit operator steps. */
import { readFile, writeFile } from "node:fs/promises";
import { parseArgs } from "node:util";

import { parseReplay } from "./lib/capacity-replay.ts";
import { parseScript } from "./lib/capacity-script.ts";
import { parseJson } from "./lib/json.ts";
import { liveUpstream } from "./team-proof-live-proxy.ts";

const { values } = parseArgs({
	options: {
		namespace: { type: "string", default: "capacity-bench-20261030" },
		replay: { type: "string" },
		out: { type: "string" },
		"tool-mode": { type: "string", default: "mixed-read" },
		// The scripted replies of `--tool-mode script` (scripts/lib/capacity-script.ts).
		script: { type: "string" },
		// The namespaces whose Pods may call the provider; the fixture's own when absent.
		client: { type: "string", multiple: true, default: [] },
		// Also serve the Slack Web API fake of the turn-roll drill, as the Service `slack`.
		slack: { type: "boolean", default: false },
		// Also serve the team proof's recording forwarder to this model gateway, as the Service `live`.
		"live-upstream": { type: "string" },
	},
});
if (
	!/^capacity-bench-[a-z0-9-]+$/u.test(values.namespace) ||
	values.replay === undefined ||
	values.replay === "" ||
	values.out === undefined ||
	values.out === ""
) {
	throw new Error("Use a capacity-bench-* namespace and supply --replay and --out");
}
if (!["none", "mixed-read", "roll", "script"].includes(values["tool-mode"])) {
	throw new Error("--tool-mode must be none|mixed-read|roll|script");
}
const scripted = values.script !== undefined && values.script !== "";
if ((values["tool-mode"] === "script") !== scripted) {
	throw new Error("--script goes with --tool-mode script, and only with it");
}
const clients = values.client.length === 0 ? [values.namespace] : values.client;
if (!clients.every((client) => /^[a-z0-9](?:[-a-z0-9]{0,61}[a-z0-9])?$/u.test(client))) {
	throw new Error("--client must name a namespace");
}
const replay = parseReplay(parseJson(await readFile(values.replay, "utf8")));
const data: Record<string, string> = { "replay.json": JSON.stringify(replay) };
if (scripted) {
	// The provider parses the file itself; reject a bad one here, before anything is applied.
	const text = await readFile(values.script ?? "", "utf8");
	parseScript(parseJson(text));
	data["script.json"] = text;
}
const sources = [
	"capacity-provider.ts",
	"lib/capacity-replay.ts",
	"lib/capacity-script.ts",
	"lib/json.ts",
];
if (values.slack) {
	sources.push("slack-fake.ts");
}
const live = values["live-upstream"];
if (live !== undefined) {
	liveUpstream(live);
	sources.push("team-proof-live-proxy.ts");
}
for (const file of sources) {
	data[file.replaceAll("/", "__")] = await readFile(new URL(file, import.meta.url), "utf8");
}
const image =
	"node:24.22.3-trixie-slim@sha256:4d00acb4bcc42c454c4eb801526f7ad7f772ea3bd4fd168c5cc2e384abcbb9d4";

/**
 * One Node program of the ConfigMap, as a Deployment, a Service and the policy that admits the clients. Its egress is
 * closed unless the program forwards to a gateway outside the cluster.
 */
function serve(name: string, command: readonly string[], egress: readonly unknown[] = []) {
	const labels = { "app.kubernetes.io/name": `capacity-${name}` };
	const metadata = { namespace: values.namespace, labels };
	return [
		{
			apiVersion: "apps/v1",
			kind: "Deployment",
			metadata: { ...metadata, name },
			spec: {
				replicas: 1,
				selector: { matchLabels: labels },
				template: {
					metadata: { labels },
					spec: {
						automountServiceAccountToken: false,
						securityContext: {
							runAsNonRoot: true,
							runAsUser: 1000,
							seccompProfile: { type: "RuntimeDefault" },
						},
						containers: [
							{
								name,
								image,
								command: ["node", ...command],
								ports: [{ containerPort: 8080 }],
								securityContext: {
									allowPrivilegeEscalation: false,
									readOnlyRootFilesystem: true,
									capabilities: { drop: ["ALL"] },
								},
								resources: {
									requests: { cpu: "100m", memory: "64Mi" },
									limits: { cpu: "1", memory: "256Mi" },
								},
								readinessProbe: { httpGet: { path: "/health", port: 8080 } },
								volumeMounts: [{ name: "source", mountPath: "/app", readOnly: true }],
							},
						],
						volumes: [
							{
								name: "source",
								configMap: {
									name: "replay",
									items: [
										...Object.keys(data)
											.filter((key) => key !== "replay.json")
											.map((key) => ({ key, path: key.replaceAll("__", "/") })),
										{ key: "replay.json", path: "replay.json" },
									],
								},
							},
						],
					},
				},
			},
		},
		{
			apiVersion: "v1",
			kind: "Service",
			metadata: { ...metadata, name },
			spec: {
				selector: labels,
				ports: [{ port: 8080, targetPort: 8080 }],
			},
		},
		{
			apiVersion: "networking.k8s.io/v1",
			kind: "NetworkPolicy",
			metadata: { ...metadata, name },
			spec: {
				podSelector: { matchLabels: labels },
				policyTypes: ["Ingress", "Egress"],
				egress,
				ingress: [
					{
						from: clients.map((client) => ({
							namespaceSelector: { matchLabels: { "kubernetes.io/metadata.name": client } },
						})),
						ports: [{ protocol: "TCP", port: 8080 }],
					},
				],
			},
		},
	];
}

await writeFile(
	values.out,
	JSON.stringify(
		{
			apiVersion: "v1",
			kind: "List",
			items: [
				{
					apiVersion: "v1",
					kind: "Namespace",
					metadata: {
						name: values.namespace,
						labels: {
							"pod-security.kubernetes.io/enforce": "restricted",
							"capacity-bench": "synthetic",
						},
					},
				},
				{
					apiVersion: "v1",
					kind: "ConfigMap",
					metadata: { namespace: values.namespace, name: "replay" },
					data,
				},
				...serve("replay", [
					"/app/capacity-provider.ts",
					"--replay",
					"/app/replay.json",
					"--tool-mode",
					values["tool-mode"],
					...(scripted ? ["--script", "/app/script.json"] : []),
				]),
				...(values.slack ? serve("slack", ["/app/slack-fake.ts"]) : []),
				...(live === undefined
					? []
					: serve(
							"live",
							["/app/team-proof-live-proxy.ts", "--upstream", live],
							// DNS, and HTTPS to the gateway.
							[
								{
									ports: [
										{ protocol: "UDP", port: 53 },
										{ protocol: "TCP", port: 53 },
									],
								},
								{ ports: [{ protocol: "TCP", port: 443 }] },
							],
						)),
			],
		},
		null,
		2,
	),
	{ flag: "wx" },
);
