/** An admitted item ID can exceed the range of exact JavaScript integers. Keep it as text. */
export const WORK_ITEM_ID = /^[1-9]\d{0,18}$/u;
