/** Everything is IST (UTC+5:30, no DST) and dates are YYYY-MM-DD, matching the phone's local_date. */
export const IST_OFFSET = 330 * 60_000;
export const DAY = 86_400_000;

export const istDate = (ms: number) => new Date(ms + IST_OFFSET).toISOString().slice(0, 10);
export const dayStart = (date: string) => Date.parse(`${date}T00:00:00Z`) - IST_OFFSET;
export const addDays = (date: string, n: number) => istDate(dayStart(date) + n * DAY + 12 * 3_600_000);
export const clock = (ms: number) => new Date(ms + IST_OFFSET).toISOString().slice(11, 16);
export const today = () => istDate(Date.now());

export const hm = (minutes: number) => {
  const m = Math.round(minutes);
  return m >= 60 ? `${Math.floor(m / 60)}h ${String(m % 60).padStart(2, "0")}m` : `${m}m`;
};
export const rupees = (paise: number) => "₹" + Math.round(paise / 100).toLocaleString("en-IN");

/** Resolves optional start/end dates (inclusive) with a default span ending today. */
export function range(start_date?: string, end_date?: string, defaultDays = 7) {
  const end = end_date ?? today();
  const start = start_date ?? addDays(end, -(defaultDays - 1));
  return { start, end, from: dayStart(start), to: dayStart(end) + DAY };
}
