import { getOutlineDocument } from "@/api/sdk.gen";
import type { OwnItemRead } from "@/domain/integrations/contract/define-integration";
import { ownDocument } from "./own-document";

export const readDocument: OwnItemRead = async (path, signal) => {
	const { data } = await getOutlineDocument({ path, signal, throwOnError: true });
	return ownDocument(data);
};
