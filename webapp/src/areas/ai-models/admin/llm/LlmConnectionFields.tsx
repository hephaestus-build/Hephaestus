import { ChevronsUpDownIcon } from "lucide-react";
import { useId } from "react";

import {
	LLM_API_PROTOCOL_LABELS,
	LLM_API_PROTOCOL_SELECT_ITEMS,
	llmApiProtocolDescription,
} from "@/areas/ai-models/lib/llm-api-protocol-labels";
import {
	type FieldErrors,
	type LlmConnectionFormField,
	validateLlmConnectionForm,
} from "@/areas/ai-models/lib/llm-form-validation";
import {
	authModeDefaultFor,
	baseUrlDefaultFor,
	type LlmApiProtocol,
	type LlmAuthMode,
	type OpenAiConnectionIdentity,
	PROVIDER_PRESET_LABELS,
	PROVIDER_PRESET_ORDER,
	PROVIDER_PRESET_SELECT_ITEMS,
	type ProviderPreset,
	presetForConnection,
} from "@/areas/ai-models/lib/llm-provider-type";
import {
	AI_CONNECTION_PLATFORM_META,
	AI_CONNECTION_PLATFORMS,
	type AiConnectionPlatform,
} from "@/components/icons/ai-connection-platform-logos";
import { AiMark } from "@/components/icons/AiMark";
import { Checkbox } from "@/components/ui/checkbox";
import {
	Combobox,
	ComboboxContent,
	ComboboxEmpty,
	ComboboxIcon,
	ComboboxItem,
	ComboboxItemIndicator,
	ComboboxList,
	ComboboxSearchInput,
	ComboboxTrigger,
} from "@/components/ui/combobox";
import {
	Field,
	FieldContent,
	FieldDescription,
	FieldError,
	FieldGroup,
	FieldLabel,
} from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import {
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import { hasText } from "@/lib/text";

export interface LlmConnectionFieldsValue {
	displayName: string;
	baseUrl: string;
	preset: ProviderPreset;
	apiProtocol: LlmApiProtocol;
	authMode: LlmAuthMode;
	/** Always blank on open: a stored key is never read back to the browser. */
	apiKey: string;
	clearApiKey: boolean;
	connectionPlatform?: AiConnectionPlatform;
}

const PLATFORM_OPTIONS = ["NONE", ...AI_CONNECTION_PLATFORMS] as const;

function platformLabel(platform: (typeof PLATFORM_OPTIONS)[number]): string {
	return platform === "NONE"
		? "Not listed or unknown"
		: AI_CONNECTION_PLATFORM_META[platform].label;
}

type EditedConnection = OpenAiConnectionIdentity & {
	displayName: string;
	authMode?: LlmAuthMode;
	connectionPlatform?: AiConnectionPlatform;
};

export function connectionFieldsValueOf(
	connection: EditedConnection | null,
): LlmConnectionFieldsValue {
	return {
		displayName: connection?.displayName ?? "",
		baseUrl: connection?.baseUrl ?? baseUrlDefaultFor("OPENAI"),
		preset: connection ? presetForConnection(connection) : "OPENAI",
		apiProtocol: connection?.apiProtocol ?? "openai-responses",
		authMode: connection?.authMode ?? "BEARER",
		apiKey: "",
		clearApiKey: false,
		connectionPlatform: connection?.connectionPlatform,
	};
}

export function validateConnectionFields(
	value: LlmConnectionFieldsValue,
	isEdit: boolean,
): FieldErrors<LlmConnectionFormField> {
	return validateLlmConnectionForm({
		displayName: value.displayName,
		// Immutable once created, so an edit neither sends nor validates it.
		baseUrl: isEdit ? undefined : value.baseUrl,
	});
}

export function apiKeyLine({
	hasApiKey,
	apiKeyLast4,
}: {
	hasApiKey: boolean;
	apiKeyLast4?: string;
}): string {
	if (!hasApiKey) {
		return "No API key";
	}
	return hasText(apiKeyLast4) ? `Key ends in ${apiKeyLast4}` : "Key stored";
}

export interface LlmConnectionFieldsProps {
	value: LlmConnectionFieldsValue;
	onChange: (value: LlmConnectionFieldsValue) => void;
	errors: FieldErrors<LlmConnectionFormField>;
	isEdit: boolean;
	hasApiKey: boolean;
	apiKeyLast4?: string;
}

export function LlmConnectionFields({
	value,
	onChange,
	errors,
	isEdit,
	hasApiKey,
	apiKeyLast4,
}: LlmConnectionFieldsProps) {
	const update = (patch: Partial<LlmConnectionFieldsValue>) => onChange({ ...value, ...patch });

	const presetLabelId = useId();
	const apiProtocolLabelId = useId();
	const connectionPlatformId = useId();
	const connectionPlatformLabelId = useId();
	const authModeLabelId = useId();
	const apiProtocolDescription = llmApiProtocolDescription(value.apiProtocol);

	const baseUrlWasTypedByHand =
		hasText(value.baseUrl) && value.baseUrl !== baseUrlDefaultFor(value.preset);
	const presetChange = (next: ProviderPreset): Partial<LlmConnectionFieldsValue> => {
		let { apiProtocol } = value;
		if (next === "ANTHROPIC") {
			apiProtocol = "anthropic-messages";
		} else if (apiProtocol === "anthropic-messages") {
			apiProtocol = "openai-responses";
		}
		return {
			preset: next,
			authMode: authModeDefaultFor(next),
			apiProtocol,
			...(baseUrlWasTypedByHand ? {} : { baseUrl: baseUrlDefaultFor(next) }),
		};
	};

	const applyApiProtocol = (next: LlmApiProtocol) => {
		// Anthropic serves only its Messages API, and OpenAI and Azure OpenAI do not serve it.
		const presetServesIt =
			value.preset === "OTHER" ||
			(value.preset === "ANTHROPIC") === (next === "anthropic-messages");
		update({
			...(presetServesIt
				? {}
				: presetChange(next === "anthropic-messages" ? "ANTHROPIC" : "OTHER")),
			apiProtocol: next,
		});
	};

	return (
		<>
			<Field invalid={Boolean(errors.displayName)}>
				<FieldLabel>Display name</FieldLabel>
				<Input
					value={value.displayName}
					onChange={(event) => update({ displayName: event.target.value })}
					placeholder="e.g. Production OpenAI"
					// Inert under `noValidate`, but it is what announces the field as required (SC 3.3.2).
					required
				/>
				{hasText(errors.displayName) && <FieldError match>{errors.displayName}</FieldError>}
			</Field>

			{!isEdit && (
				<FieldGroup className="gap-3">
					<Field>
						<FieldLabel id={presetLabelId}>Endpoint preset</FieldLabel>
						<Select
							items={PROVIDER_PRESET_SELECT_ITEMS}
							value={value.preset}
							onValueChange={(next) => {
								if (hasText(next)) {
									update(presetChange(next));
								}
							}}
						>
							<SelectTrigger className="w-full">
								<SelectValue />
							</SelectTrigger>
							<SelectContent aria-labelledby={presetLabelId}>
								{PROVIDER_PRESET_ORDER.map((item) => (
									<SelectItem key={item} value={item}>
										{PROVIDER_PRESET_LABELS[item]}
									</SelectItem>
								))}
							</SelectContent>
						</Select>
						{value.preset === "AZURE_OPENAI_V1" && (
							<FieldDescription>
								Replace RESOURCE below with your Azure resource name. The v1 API does not need an
								api-version parameter.
							</FieldDescription>
						)}
					</Field>

					<Field>
						<FieldLabel id={apiProtocolLabelId}>API</FieldLabel>
						<Select
							items={LLM_API_PROTOCOL_SELECT_ITEMS}
							value={value.apiProtocol}
							onValueChange={(next) => {
								if (hasText(next)) {
									applyApiProtocol(next);
								}
							}}
						>
							<SelectTrigger className="w-full">
								<SelectValue />
							</SelectTrigger>
							<SelectContent aria-labelledby={apiProtocolLabelId}>
								{LLM_API_PROTOCOL_SELECT_ITEMS.map((item) => (
									<SelectItem key={item.value} value={item.value}>
										{item.label}
									</SelectItem>
								))}
							</SelectContent>
						</Select>
						{hasText(apiProtocolDescription) && (
							<FieldDescription>{apiProtocolDescription}</FieldDescription>
						)}
					</Field>
				</FieldGroup>
			)}

			{isEdit && (
				<Field>
					<FieldLabel>API</FieldLabel>
					<Input value={LLM_API_PROTOCOL_LABELS[value.apiProtocol].label} disabled />
				</Field>
			)}

			<Field invalid={Boolean(errors.baseUrl)}>
				<FieldLabel>Base URL</FieldLabel>
				<Input
					type="url"
					value={value.baseUrl}
					onChange={(event) => update({ baseUrl: event.target.value })}
					disabled={isEdit}
					placeholder="https://api.openai.com/v1"
					required={!isEdit}
					autoComplete="off"
				/>
				{value.apiProtocol === "anthropic-messages" && (
					<FieldDescription>
						Use the API root without /v1. Hephaestus adds /v1/messages.
					</FieldDescription>
				)}
				{isEdit && (
					<FieldDescription>
						Endpoint, API and authentication cannot change. Add a connection instead.
					</FieldDescription>
				)}
				{hasText(errors.baseUrl) && <FieldError match>{errors.baseUrl}</FieldError>}
			</Field>

			<Field>
				<FieldLabel id={connectionPlatformLabelId} htmlFor={connectionPlatformId}>
					Service receiving requests{" "}
					<span className="font-normal text-muted-foreground">(optional)</span>
				</FieldLabel>
				<Combobox
					items={PLATFORM_OPTIONS}
					value={value.connectionPlatform ?? "NONE"}
					onValueChange={(platform) => {
						if (platform !== null) {
							update({ connectionPlatform: platform === "NONE" ? undefined : platform });
						}
					}}
					itemToStringLabel={platformLabel}
				>
					<ComboboxTrigger id={connectionPlatformId} className="w-full justify-between">
						<span className="flex min-w-0 items-center gap-2">
							{value.connectionPlatform && <AiMark platform={value.connectionPlatform} size="sm" />}
							<span className="truncate">{platformLabel(value.connectionPlatform ?? "NONE")}</span>
						</span>
						<ComboboxIcon>
							<ChevronsUpDownIcon className="size-4 opacity-50" />
						</ComboboxIcon>
					</ComboboxTrigger>
					<ComboboxContent align="start">
						<ComboboxSearchInput placeholder="Search services…" aria-label="Search services" />
						<ComboboxEmpty>
							No matching service. Leave this blank if it is not listed.
						</ComboboxEmpty>
						<ComboboxList aria-labelledby={connectionPlatformLabelId}>
							{(platform: (typeof PLATFORM_OPTIONS)[number]) => (
								<ComboboxItem key={platform} value={platform}>
									{platform !== "NONE" && <AiMark platform={platform} size="sm" />}
									<span className="truncate">{platformLabel(platform)}</span>
									<ComboboxItemIndicator />
								</ComboboxItem>
							)}
						</ComboboxList>
					</ComboboxContent>
				</Combobox>
				<FieldDescription>
					For example, Logos, Azure, or a gateway. A logo does not show who runs the model or where
					data stays.
				</FieldDescription>
			</Field>

			{!isEdit && value.preset === "OTHER" && (
				<Field>
					<FieldLabel id={authModeLabelId}>Authentication</FieldLabel>
					<Select
						items={[
							{ value: "BEARER", label: "Bearer token" },
							{ value: "API_KEY", label: "api-key header" },
						]}
						value={value.authMode}
						onValueChange={(next) => {
							if (hasText(next)) {
								update({ authMode: next });
							}
						}}
					>
						<SelectTrigger className="w-full">
							<SelectValue />
						</SelectTrigger>
						<SelectContent aria-labelledby={authModeLabelId}>
							<SelectItem value="BEARER">Bearer token</SelectItem>
							<SelectItem value="API_KEY">api-key header</SelectItem>
						</SelectContent>
					</Select>
				</Field>
			)}

			<FieldGroup className="gap-3">
				<Field>
					<FieldLabel>API key</FieldLabel>
					<Input
						type="password"
						value={value.apiKey}
						onChange={(event) => update({ apiKey: event.target.value })}
						disabled={value.clearApiKey}
						placeholder={hasApiKey ? apiKeyLine({ hasApiKey, apiKeyLast4 }) : "Enter API key"}
						autoComplete="off"
					/>
					<FieldDescription>
						{hasApiKey ? "Leave blank to keep the current key." : "The key is stored encrypted."}
					</FieldDescription>
				</Field>

				{hasApiKey && (
					<Field orientation="horizontal">
						<Checkbox
							checked={value.clearApiKey}
							onCheckedChange={(checked) =>
								update({ clearApiKey: checked, ...(checked && { apiKey: "" }) })
							}
						/>
						<FieldContent>
							<FieldLabel className="font-normal">Remove stored API key</FieldLabel>
						</FieldContent>
					</Field>
				)}
			</FieldGroup>
		</>
	);
}
