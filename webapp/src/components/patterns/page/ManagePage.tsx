import type { ReactElement, ReactNode } from "react";

import { PageBackLink } from "@/components/patterns/details/PageBack";
import { Button } from "@/components/ui/button";
import { PageHeader } from "./PageHeader";
import { PageLayout } from "./PageLayout";

interface ManagePageProps {
	title: string;
	/** The link to the page the reader left, with its filters. */
	backTo: { name: string; render: ReactElement };
	width?: "standard" | "focused";
	actions?: ReactElement;
	children: ReactNode;
}

/** Use the standard width for a list and focused for a single record. */
export function ManagePage({ title, backTo, width, actions, children }: ManagePageProps) {
	return (
		<PageLayout width={width}>
			<PageHeader
				back={<PageBackLink render={backTo.render}>{`Back to ${backTo.name}`}</PageBackLink>}
				title={title}
				actions={actions}
			/>
			{children}
		</PageLayout>
	);
}

/** The link in the page header for readers who can change the list or record. */
export function ManageButton({ render }: { render: ReactElement }) {
	return (
		<Button variant="outline" size="sm" render={render}>
			Manage
		</Button>
	);
}
