export interface Person {
  token: string;
  id: string;
}
export function call<T = unknown>(
  method: string,
  path: string,
  token: string | null,
  body?: unknown,
  expected?: number[],
): Promise<T>;
export function upload(path: string, token: string): Promise<unknown>;
export function phone(): string;
export function otpSignIn(path: string, number: string, extra?: Record<string, unknown>): Promise<Person>;
export function enrolAdmin(email: string, password: string): Promise<{ secret: string; token: string }>;
export function worker(name: string, approver: string): Promise<Person>;
export function customer(name: string): Promise<Person>;
export function book(who: Person, preferred?: Person): Promise<string>;
export function accept(who: Person): Promise<void>;
