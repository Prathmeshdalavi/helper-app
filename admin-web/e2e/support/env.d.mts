export const API: string;
export const DB: string;
export const PASSWORD: string;
export const OWNER: { email: string; password: string; phone: string };
export const ROLES: string[];
export const emailFor: (role: string) => string;
export function sql(statement: string): string;
