import { getFigJamBoard } from "@/api/sdk.gen";
import type { OwnItemRead } from "@/domain/integrations/contract/define-integration";
import { ownBoard } from "./own-board";

export const readBoard: OwnItemRead = async (path, signal) => {
	const { data } = await getFigJamBoard({ path, signal, throwOnError: true });
	return ownBoard(data);
};
