import { createFileRoute } from "@tanstack/react-router";

import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { organizationAdminHead } from "@/modules/platform/navigation/shared/page-title";

import { LoginProvidersContainer } from "./LoginProvidersContainer";

export const Route = createFileRoute("/_authenticated/admin/login-providers")({
	head: organizationAdminHead(PAGE_LABELS["login-providers"]),
	component: LoginProvidersContainer,
});
