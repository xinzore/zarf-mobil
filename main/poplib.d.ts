declare module 'poplib' {
    export default class POP3Client {
        constructor(port: number, host: string, options?: any);
        on(event: string, callback: (...args: any[]) => void): void;
        quit(): void;
        retr(msgNumber: number): void;
        login(user: string, pass: string): void;
        uidl(msgNumber?: number): void;
    }
}
