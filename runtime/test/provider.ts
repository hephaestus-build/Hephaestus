/** The key of the provider in each test. `Workers` refuses an engine that stored or printed it. */
export const plantedKey = "planted-provider-key-5d1c0f";

/** What Java grants for a call, with the properties of its model. */
export function granted(
	model: { maxOutput?: number; imageTokens?: number; answerTool?: boolean } = {},
) {
	const { maxOutput = 8192, answerTool = false, imageTokens } = model;
	return {
		state: "granted",
		lease: "lease",
		expires: "2099-01-01T00:00:00Z",
		maxOutput,
		answerTool,
		...(imageTokens === undefined ? {} : { imageTokens }),
	};
}

/** The one answer of Java that carries the address and the key. */
export const permission = {
	state: "send",
	url: "https://provider/v1/chat/completions",
	model: "test",
	key: { header: "authorization", value: plantedKey },
};
