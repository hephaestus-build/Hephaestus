/** Render the isolated replay provider. Applying and deleting it remain explicit operator steps. */
import { readFile, writeFile } from "node:fs/promises";
import { parseArgs } from "node:util";

import { parseReplay } from "./lib/capacity-replay.ts";
import { parseJson } from "./lib/json.ts";

const { values } = parseArgs({
	options: {
		namespace: { type: "string", default: "capacity-bench-20261030" },
		replay: { type: "string" },
		out: { type: "string" },
		"tool-mode": { type: "string", default: "mixed-read" },
		// The namespaces whose Pods may call the provider; the fixture's own when absent.
		client: { type: "string", multiple: true, default: [] },
		// Also serve the Slack Web API fake of the turn-roll drill, as the Service `slack`.
		slack: { type: "boolean", default: false },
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
if (!["none", "mixed-read", "roll"].includes(values["tool-mode"])) {
	throw new Error("--tool-mode must be none|mixed-read|roll");
}
const clients = values.client.length === 0 ? [values.namespace] : values.client;
if (!clients.every((client) => /^[a-z0-9](?:[-a-z0-9]{0,61}[a-z0-9])?$/u.test(client))) {
	throw new Error("--client must name a namespace");
}
const replay = parseReplay(parseJson(await readFile(values.replay, "utf8")));
const data: Record<string, string> = { "replay.json": JSON.stringify(replay) };
const sources = ["capacity-provider.ts", "lib/capacity-replay.ts", "lib/json.ts"];
if (values.slack) {
	sources.push("slack-fake.ts");
}
for (const file of sources) {
	data[file.replaceAll("/", "__")] = await readFile(new URL(file, import.meta.url), "utf8");
}
const image =
	"node:26.15.1-trixie-slim@sha256:a74d637856659a6f5bb7e8e815a0c9c0be1901711ae0d0279c1e8a53e8d0c27e";

/**
 * One Node program of the ConfigMap, as a Deployment, a Service and the policy that admits the clients. Its egress is
 * closed.
 */
function serve(name: string, command: readonly string[]) {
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
				egress: [],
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
				]),
				...(values.slack ? serve("slack", ["/app/slack-fake.ts"]) : []),
			],
		},
		null,
		2,
	),
	{ flag: "wx" },
);
