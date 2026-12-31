import assert from "node:assert/strict";
import { test } from "node:test";
import {
	profiles,
	layersFor,
	rendered,
	memoryCalculator,
	get,
	nameOf,
	kindOf,
	scheduledBackup,
	podSpec,
	workload,
	workloads,
	adminBundle,
	byTier,
	clusterScoped,
	podTemplates,
	fitTotals,
	backupsOn,
	rolloutAccess,
} from "./kubernetes-chart-render-support.ts";

await test("the server keeps headroom for native memory and reserves its measured threads", () => {
	// With no headroom, the calculator gives the heap all the rest of the limit, and native memory pushes the
	// container past it. The thread count does not follow the reviews: their work runs on virtual threads.
	const defaults = { headRoom: "15", threads: "200" };
	for (const name of profiles) {
		assert.deepEqual(memoryCalculator(layersFor(name)), defaults, name);
	}
	assert.deepEqual(
		memoryCalculator([
			...layersFor("cluster"),
			{ server: { jvm: { headRoomPercent: 20, threadCount: 300 } } },
		]),
		{ headRoom: "20", threads: "300" },
	);
});

await test("a backup Pod never preempts, and every role and Job of the release outranks it", () => {
	const s3 = { bucket: "hephaestus-backups", endpoint: "s3.example.com", region: "eu-central-1" };
	const resources = rendered([
		...layersFor("small"),
		{
			postgresql: {
				metrics: { enabled: true },
				majorVersion: 19,
				backup: { clientTlsSecret: "hephaestus-postgresql-backup-tls", enabled: true, s3 },
			},
		},
	]);
	const classes = new Map(
		resources
			.filter((resource) => kindOf(resource) === "PriorityClass")
			.map((resource) => [nameOf(resource), resource]),
	);
	const classOf = (spec: unknown) => {
		const priorityClass = classes.get(String(get(spec, "priorityClassName")));
		assert.ok(priorityClass, String(get(spec, "priorityClassName")));
		return priorityClass;
	};
	const backups = resources.filter(
		(resource) =>
			scheduledBackup(resource) ||
			(kindOf(resource) === "Job" && nameOf(resource).includes("-postgresql-backup-stanza-")),
	);
	// The two scheduled backups and the stanza Job of this release.
	assert.equal(backups.length, 3);
	const backupClasses = backups.map((resource) =>
		classOf(
			kindOf(resource) === "CronJob"
				? get(resource, "spec", "jobTemplate", "spec", "template", "spec")
				: podSpec(resource),
		),
	);
	for (const priorityClass of backupClasses) {
		// When the node's requests are full, a backup waits for room instead of preempting another Pod.
		assert.equal(get(priorityClass, "preemptionPolicy"), "Never");
	}
	const backupValue = Math.max(
		...backupClasses.map((priorityClass) => Number(get(priorityClass, "value"))),
	);
	const others = [
		...workloads(resources).map((resource) => podSpec(resource)),
		...resources
			.filter((resource) => kindOf(resource) === "Job" && !backups.includes(resource))
			.map((resource) => podSpec(resource)),
	];
	for (const spec of others) {
		assert.ok(
			Number(get(classOf(spec), "value")) > backupValue,
			String(get(spec, "priorityClassName")),
		);
	}
	assert.equal(
		get(classOf(podSpec(workload(resources, "server"))), "preemptionPolicy"),
		"PreemptLowerPriority",
	);
});
await test("the cluster profile renders only namespaced objects, and its PriorityClasses are the admin bundle's", () => {
	const resources = rendered(layersFor("cluster"));
	assert.deepEqual(
		resources.filter((resource) => clusterScoped.has(String(resource.kind))).map(nameOf),
		[],
	);
	const classNames = new Set(
		adminBundle.filter((resource) => resource.kind === "PriorityClass").map(nameOf),
	);
	assert.deepEqual([...classNames].toSorted(), ["hephaestus-backups", "hephaestus-roles"]);
	for (const spec of podTemplates(resources)) {
		assert.ok(classNames.has(String(get(spec, "priorityClassName"))));
	}
});
await test("the admin bundle's PriorityClasses are the ones that the chart creates on a cluster of its own", () => {
	const created = rendered(layersFor("small")).filter(
		(resource) => resource.kind === "PriorityClass",
	);
	const classes = adminBundle.filter((resource) => resource.kind === "PriorityClass");
	assert.deepEqual(byTier(classes), byTier(created));
});

await test("a small node has room for the runtime, a replacement server and a database backup", () => {
	const resources = rendered([...layersFor("small"), rolloutAccess, backupsOn]);
	const { steady, upgrade } = fitTotals(resources);
	for (const phase of [steady, upgrade]) {
		assert.ok(phase.cpu <= 3.5 * 0.95 - 0.21, String(phase.cpu));
		assert.ok(phase.memory <= (14_196 * 0.95 - 262) * 2 ** 20, String(phase.memory));
	}
});
