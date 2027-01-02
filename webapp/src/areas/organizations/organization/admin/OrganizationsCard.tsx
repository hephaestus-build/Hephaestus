import type { OrganizationView } from "@/api/types.gen";
import type { PanelState } from "@/lib/panel-state";
import type { MorePages } from "@/runtime/tanstack-query/infinite-list";
import {
	OrganizationChange,
	changeLabels,
	type OrganizationChangeKind,
	type OrganizationChangeProps,
} from "./OrganizationChange";

import { Building2 } from "lucide-react";
import { LoadMore } from "@/components/patterns/results/LoadMore";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Skeleton } from "@/components/ui/skeleton";
import {
	OrganizationEnrollmentForm,
	type OrganizationEnrollmentFormProps,
} from "./OrganizationEnrollmentForm";

export interface OrganizationsCardProps {
	state: PanelState<MorePages & { organizations: OrganizationView[] }>;
	enrollment?: OrganizationEnrollmentFormProps;
	change?: OrganizationChangeProps;
	onSelect: (organization: OrganizationView, action: OrganizationChangeKind) => void;
	checkingId?: number;
	onAdd: () => void;
	onChangeFirst: (organization: OrganizationView) => void;
}
const stateLabels = { ACTIVE: "Active", SUSPENDED: "Suspended", ERASING: "Scheduled for erasure" };

function choices(row: OrganizationView): OrganizationChangeKind[] {
	switch (row.state) {
		case "ERASING": {
			return ["CANCEL_ERASURE"];
		}
		case "SUSPENDED": {
			return ["RESUME", "CHANGE_HOST", "REQUEST_ERASURE"];
		}
		case "ACTIVE": {
			return row.first
				? ["RENAME", "EMERGENCY"]
				: ["RENAME", "CHANGE_HOST", "SUSPEND", "EMERGENCY"];
		}
	}
}

export function OrganizationsCard({
	change,
	onSelect,
	state,
	enrollment,
	checkingId,
	onAdd,
	onChangeFirst,
}: OrganizationsCardProps) {
	return (
		<Card>
			<CardHeader>
				<CardTitle
					className="flex items-center gap-2"
					render={
						<h2>
							<Building2 className="size-4 text-muted-foreground" aria-hidden />
							Organizations
						</h2>
					}
				/>
				<CardDescription>
					Each organization has its own address, accounts and workspaces.
				</CardDescription>
			</CardHeader>
			<CardContent className="grid gap-4">
				{state.status === "loading" && <Skeleton className="h-16 rounded-lg" />}
				{state.status === "error" && (
					<QueryErrorAlert title="We could not load organizations" {...state} />
				)}
				{state.status === "ready" && (
					<>
						{state.refreshFailure && (
							<QueryErrorAlert
								title="The organization list may be out of date"
								{...state.refreshFailure}
							/>
						)}
						{change && <OrganizationChange {...change} />}
						{!change && enrollment && <OrganizationEnrollmentForm {...enrollment} />}
						{!change && !enrollment && (
							<>
								{state.organizations.length === 0 ? (
									<p className="text-sm text-muted-foreground">No organizations yet.</p>
								) : (
									<ul className="divide-y">
										{state.organizations.map((organization) => (
											<li
												key={organization.id}
												className="flex flex-wrap items-center justify-between gap-3 py-3 first:pt-0"
											>
												<div className="min-w-0 space-y-1">
													<div className="flex flex-wrap items-center gap-2">
														<span className="text-sm font-medium break-all">
															{organization.name}
														</span>
														{organization.first && (
															<Badge variant="outline">First organization</Badge>
														)}
														{organization.state !== "ACTIVE" && (
															<Badge variant="secondary">{stateLabels[organization.state]}</Badge>
														)}
													</div>
													<p className="text-sm break-all text-muted-foreground">
														{organization.host}
														{organization.eraseAfter && (
															<>
																{" "}
																· Erasure on{" "}
																<time dateTime={organization.eraseAfter.toISOString()}>
																	{organization.eraseAfter.toLocaleDateString()}
																</time>
															</>
														)}
													</p>
												</div>
												<div className="flex flex-wrap gap-2">
													{choices(organization).map((option) => (
														<Button
															key={option}
															size="sm"
															type="button"
															variant="outline"
															aria-label={`${changeLabels[option]} · ${organization.name}`}
															disabled={checkingId !== undefined}
															onClick={() => onSelect(organization, option)}
														>
															{changeLabels[option]}
														</Button>
													))}
													{!organization.first && organization.state === "ACTIVE" && (
														<Button
															type="button"
															variant="outline"
															size="sm"
															pending={checkingId === organization.id}
															disabled={checkingId !== undefined}
															aria-label={`First administrator for ${organization.name}`}
															onClick={() => onChangeFirst(organization)}
														>
															First administrator
														</Button>
													)}
												</div>
											</li>
										))}
									</ul>
								)}
								<LoadMore {...state} loadOnPress items="more organizations" />
								<Button
									className="justify-self-start"
									type="button"
									disabled={checkingId !== undefined}
									onClick={onAdd}
								>
									Add organization
								</Button>
							</>
						)}
					</>
				)}
			</CardContent>
		</Card>
	);
}
