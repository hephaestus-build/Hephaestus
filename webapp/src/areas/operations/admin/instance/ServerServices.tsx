import { Link } from "@tanstack/react-router";
import type { ServerOperations } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { InlineLink } from "@/components/ui/inline-link";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { getProviderLabel } from "@/lib/provider/provider-labels";
import { elapsedTime, stageTime } from "@/lib/review-flow";

const gigabytes = (bytes: number) =>
	new Intl.NumberFormat(undefined, {
		style: "unit",
		unit: "gigabyte",
		maximumFractionDigits: 2,
	}).format(bytes / 1_000_000_000);

export function ServerServices({ operations }: { operations: ServerOperations }) {
	const { models, pools, inboxes, sandboxes, databaseBytes, volumeBytes, lastBackupAt, asOf } =
		operations;
	const providers = new Map<string, typeof inboxes>();
	for (const inbox of inboxes) {
		const rows = providers.get(inbox.provider) ?? [];
		rows.push(inbox);
		providers.set(inbox.provider, rows);
	}
	if (
		models.length === 0 &&
		pools.length === 0 &&
		inboxes.length === 0 &&
		!sandboxes &&
		databaseBytes === undefined &&
		!lastBackupAt
	) {
		return null;
	}
	return (
		<Card size="sm">
			<CardHeader>
				<CardTitle render={<h3>Shared services</h3>} />
			</CardHeader>
			<CardContent className="grid min-w-0 gap-5">
				<dl className="flex flex-wrap gap-x-10 gap-y-3 text-sm tabular-nums">
					{sandboxes && (
						<div>
							<dt className="text-muted-foreground">Review sandboxes</dt>
							<dd className="text-base font-semibold">
								{sandboxes.used} in use · {Math.max(sandboxes.limit - sandboxes.used, 0)} free
							</dd>
						</div>
					)}
					{databaseBytes !== undefined && (
						<div>
							<dt className="text-muted-foreground">Database</dt>
							<dd className="text-base font-semibold">
								{gigabytes(databaseBytes)}
								{volumeBytes !== undefined && <> of {gigabytes(volumeBytes)}</>}
							</dd>
						</div>
					)}
					{lastBackupAt && (
						<div>
							<dt className="text-muted-foreground">Last successful backup</dt>
							<dd className="text-base font-semibold">
								<RelativeTime value={lastBackupAt} />
							</dd>
						</div>
					)}
				</dl>
				<div className="@container">
					<div className="grid gap-6 @4xl:grid-cols-2">
						{(models.length > 0 || pools.length > 0) && (
							<div className="min-w-0 space-y-3">
								<Table aria-label="Shared model calls in the last six hours">
									<TableHeader>
										<TableRow>
											<TableHead>AI model · 6 hours</TableHead>
											<TableHead numeric>Calls</TableHead>
											<TableHead numeric>Failed</TableHead>
											<TableHead numeric>Median time</TableHead>
										</TableRow>
									</TableHeader>
									<TableBody>
										{models.map((model) => (
											<TableRow key={model.modelId ?? model.name}>
												<TableCell className="wrap-anywhere whitespace-normal">
													{model.modelId === undefined ? (
														model.name
													) : (
														<InlineLink
															render={
																<Link to="/admin/settings/models" hash={`model-${model.modelId}`} />
															}
														>
															{model.name}
														</InlineLink>
													)}
													{model.lastFailureAt && (
														<span className="block text-xs text-muted-foreground">
															Last failure <RelativeTime value={model.lastFailureAt} />
														</span>
													)}
												</TableCell>
												<TableCell numeric>{model.calls}</TableCell>
												<TableCell
													numeric
													className={model.failed > 0 ? "text-destructive" : undefined}
												>
													{model.failed}
												</TableCell>
												<TableCell numeric>
													{model.medianSeconds === undefined ? "—" : stageTime(model.medianSeconds)}
												</TableCell>
											</TableRow>
										))}
									</TableBody>
								</Table>
								{pools.length > 0 && (
									<Table aria-label="Model calls now">
										<TableHeader>
											<TableRow>
												<TableHead>Model pool</TableHead>
												<TableHead numeric>Running</TableHead>
												<TableHead numeric>Waiting</TableHead>
												<TableHead numeric>Longest wait</TableHead>
											</TableRow>
										</TableHeader>
										<TableBody>
											{pools.map((pool) => (
												<TableRow key={pool.name}>
													<TableCell className="whitespace-normal">{pool.name}</TableCell>
													<TableCell numeric>{pool.active}</TableCell>
													<TableCell numeric>{pool.waiting}</TableCell>
													<TableCell numeric>
														{pool.oldest ? elapsedTime(pool.oldest, asOf) : "—"}
													</TableCell>
												</TableRow>
											))}
										</TableBody>
									</Table>
								)}
							</div>
						)}
						{providers.size > 0 && (
							<div className="min-w-0">
								<Table aria-label="Incoming provider events">
									<TableHeader>
										<TableRow>
											<TableHead>Events · 6 hours</TableHead>
											<TableHead numeric>Received</TableHead>
											<TableHead numeric>Open</TableHead>
											<TableHead numeric>Oldest</TableHead>
											<TableHead numeric>Last sync</TableHead>
										</TableRow>
									</TableHeader>
									<TableBody>
										{[...providers].map(([provider, rows]) => {
											const synced = rows.flatMap((row) =>
												row.syncedAt ? [row.syncedAt.getTime()] : [],
											);
											const oldest = rows.flatMap((row) =>
												row.oldest ? [row.oldest.getTime()] : [],
											);
											const failed = rows.reduce((n, r) => n + r.failed, 0);
											return (
												<TableRow key={provider}>
													<TableCell>
														{getProviderLabel(provider)}
														{failed > 0 && (
															<span className="block text-xs text-destructive">
																{failed} failed
															</span>
														)}
													</TableCell>
													<TableCell numeric>{rows.reduce((n, r) => n + r.received, 0)}</TableCell>
													<TableCell numeric>{rows.reduce((n, r) => n + r.pending, 0)}</TableCell>
													<TableCell numeric>
														{oldest.length > 0
															? elapsedTime(new Date(Math.min(...oldest)), asOf)
															: "—"}
													</TableCell>
													<TableCell numeric>
														{synced.length > 0 ? (
															<RelativeTime value={new Date(Math.max(...synced))} />
														) : (
															"—"
														)}
													</TableCell>
												</TableRow>
											);
										})}
									</TableBody>
								</Table>
							</div>
						)}
					</div>
				</div>
			</CardContent>
		</Card>
	);
}
