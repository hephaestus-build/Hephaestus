import path from "node:path";

import { BaseSequencer, type TestSpecification } from "vite-plus/test/node";

import { seconds, shards } from "./app-test-shards.ts";

/**
 * Vitest gives each shard the same number of files, by a hash of the path, and starts the largest file first.
 * Some of the longest route tests are small files. They shared a shard and started last, so three workers
 * waited for them. The story tests keep Vitest's own order.
 */
export class AppTestSequencer extends BaseSequencer {
	private readonly file = (spec: TestSpecification) =>
		path.relative(this.ctx.config.root, spec.moduleId).replaceAll("\\", "/");

	override async shard(specs: TestSpecification[]): Promise<TestSpecification[]> {
		const { shard } = this.ctx.config;
		if (shard === undefined || specs.some((spec) => spec.project.name !== "app")) {
			return super.shard(specs);
		}
		const own = new Set(shards(specs.map(this.file), shard.count)[shard.index - 1]);
		return specs.filter((spec) => own.has(this.file(spec)));
	}

	override async sort(specs: TestSpecification[]): Promise<TestSpecification[]> {
		const sorted = await super.sort(specs);
		if (specs.some((spec) => spec.project.name !== "app")) {
			return sorted;
		}
		return sorted.toSorted((a, b) => seconds(this.file(b)) - seconds(this.file(a)));
	}
}
