import { Link, useElementScrollRestoration, useRouter } from "@tanstack/react-router";
import { ArrowLeft, Expand, X } from "lucide-react";
import { Suspense, type ReactNode, useLayoutEffect, useRef } from "react";

import { Button } from "@/components/ui/button";
import {
	Drawer,
	DrawerBody,
	DrawerClose,
	DrawerContent,
	DrawerHeader,
	DrawerTitle,
} from "@/components/ui/drawer";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";

import type { DetailAddress, DetailView } from "./detail-destination";
import { useArrived } from "./drawer/use-arrived";

export interface DetailPanelProps {
	view: DetailView;
	/** The number of visits since this drawer opened on the underlying page. */
	depth: number;
	/** The history entry of the page in the drawer. */
	entry: string;
	address: DetailAddress;
}

/** The drawer that `DetailBoundary` opens for a page of the workspace. */
export function DetailPanel({ view, depth, entry, address }: DetailPanelProps) {
	const router = useRouter();
	const { arrived, mounted } = useArrived();
	return (
		<Drawer
			open={arrived}
			swipeDirection="right"
			onOpenChange={(open, details) => {
				if (!open && mounted.current) {
					details.cancel();
					router.history.go(-depth);
				}
			}}
		>
			<DrawerContent size="detail">
				<DrawerHeader className="flex-row items-center gap-2">
					{depth > 1 && (
						<Button size="sm" variant="ghost" onClick={() => router.history.back()}>
							<ArrowLeft aria-hidden className="rtl:rotate-180" />
							Back
						</Button>
					)}
					<DrawerTitle data-agent-hidden className="min-w-0 flex-1 truncate">
						{view.title}
					</DrawerTitle>
					<Button
						variant="ghost"
						size="sm"
						render={
							<Link to={address.pathname} search={address.search} hash={address.hash} replace />
						}
					>
						<Expand aria-hidden />
						Expand
					</Button>
					<DrawerClose render={<Button size="icon-sm" variant="ghost" aria-label="Close" />}>
						<X aria-hidden />
					</DrawerClose>
				</DrawerHeader>
				<DetailBody key={entry} id={`detail-${entry}`}>
					<Suspense
						fallback={
							<LoadingRegion label="Loading details…">
								<Skeleton className="h-16 w-full" />
							</LoadingRegion>
						}
					>
						{view.content}
					</Suspense>
				</DetailBody>
			</DrawerContent>
		</Drawer>
	);
}

function DetailBody({ id, children }: { id: string; children: ReactNode }) {
	const content = useRef<HTMLDivElement>(null);
	const saved = useElementScrollRestoration({ id });
	// The router restores on navigation, when the new body's loading state can still be shorter
	// than the saved offset. Give the read a chance to fill the drawer before restoring it.
	useLayoutEffect(() => {
		const element = content.current;
		const body = element?.parentElement;
		if (!body || !saved || saved.scrollY === 0) {
			return;
		}
		let position = body.scrollTop;
		const observer = new ResizeObserver(() => {
			body.scrollTop = saved.scrollY;
			position = body.scrollTop;
			if (position >= saved.scrollY - 1) {
				observer.disconnect();
			}
		});
		function stopOnScroll() {
			if (body?.scrollTop !== position) {
				observer.disconnect();
			}
		}
		observer.observe(element);
		body.addEventListener("scroll", stopOnScroll);
		return () => {
			observer.disconnect();
			body.removeEventListener("scroll", stopOnScroll);
		};
	}, [saved]);
	return (
		<DrawerBody data-scroll-restoration-id={id}>
			<div ref={content} className="flow-root">
				{children}
			</div>
		</DrawerBody>
	);
}
