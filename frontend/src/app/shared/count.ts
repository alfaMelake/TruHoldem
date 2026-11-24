/** One of a thing, or several: "1 table", "6 tables". */
export function count(n: number, one: string, many: string): string {
  return `${n} ${n === 1 ? one : many}`;
}
