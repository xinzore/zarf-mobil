import Datastore from "nedb-promises";
import path from "path";
import { app } from "electron";

export interface SyncState {
    accountEmail: string;
    lastSyncUid: number;
    totalEmails: number;
    lastSyncDate: Date;
}

export class DatabaseService {
    private db: Datastore<any>;
    private syncDb: Datastore<any>;

    constructor() {
        const userDataPath = app.getPath("userData");
        this.db = Datastore.create({
            filename: path.join(userDataPath, "emails.db"),
            autoload: true,
            timestampData: true,
        });
        this.syncDb = Datastore.create({
            filename: path.join(userDataPath, "sync-state.db"),
            autoload: true,
            timestampData: true,
        });
    }

    async saveEmails(emails: any[], accountEmail?: string) {
        let maxInboxUid = 0;
        const newlyInserted: string[] = [];

        for (const email of emails) {
            if (email.id) {
                const normalizedFolder = String(email.folder || "inbox").toLowerCase();
                const numericUid = Number(email.uid ?? email.id);
                if (
                    normalizedFolder === "inbox" &&
                    Number.isFinite(numericUid) &&
                    numericUid > maxInboxUid
                ) {
                    maxInboxUid = numericUid;
                }

                let exists = await this.db.findOne({ id: email.id, accountEmail });
                if (!exists && Number.isFinite(Number(email.uid))) {
                    exists = await this.db.findOne({
                        uid: Number(email.uid),
                        folder: normalizedFolder,
                        accountEmail,
                    });
                }

                if (!exists) {
                    await this.db.insert({ ...email, accountEmail, syncedAt: new Date() });
                    newlyInserted.push(String(email.id));
                } else {
                    await this.db.update(
                        { _id: exists._id },
                        { $set: { ...email, syncedAt: new Date() } }
                    );
                }
            }
        }

        if (accountEmail && maxInboxUid > 0) {
            await this.updateSyncState(accountEmail, maxInboxUid);
        }

        return { saved: emails.length, maxUid: maxInboxUid, newlyInserted };
    }

    async getEmails(accountEmail?: string, folder?: string, limit: number = 100, skip: number = 0) {
        const query: any = {};
        if (accountEmail) query.accountEmail = accountEmail;
        if (folder) query.folder = folder;

        return await this.db
            .find(query)
            .sort({ date: -1 })
            .skip(skip)
            .limit(limit);
    }

    async getEmail(id: string, accountEmail?: string) {
        const query: any = { id };
        if (accountEmail) query.accountEmail = accountEmail;
        return await this.db.findOne(query);
    }

    async getEmailsCount(accountEmail?: string, folder?: string) {
        const query: any = {};
        if (accountEmail) query.accountEmail = accountEmail;
        if (folder) query.folder = folder;

        return await this.db.count(query);
    }

    async updateSyncState(accountEmail: string, lastSyncUid: number) {
        const existing = await this.syncDb.findOne({ accountEmail });
        const totalEmails = await this.getEmailsCount(accountEmail);

        if (!existing) {
            await this.syncDb.insert({
                accountEmail,
                lastSyncUid,
                totalEmails,
                lastSyncDate: new Date(),
            });
        } else {
            await this.syncDb.update(
                { accountEmail },
                { $set: { lastSyncUid, totalEmails, lastSyncDate: new Date() } }
            );
        }
    }

    async getSyncState(accountEmail: string): Promise<SyncState | null> {
        return await this.syncDb.findOne({ accountEmail });
    }

    async getAllSyncStates(): Promise<SyncState[]> {
        return await this.syncDb.find({});
    }

    async markEmailAsRead(id: string, accountEmail?: string) {
        const query: any = { id };
        if (accountEmail) query.accountEmail = accountEmail;

        await this.db.update(query, { $set: { read: true } });
    }

    async toggleStar(id: string, accountEmail?: string) {
        const query: any = { id };
        if (accountEmail) query.accountEmail = accountEmail;

        const email = await this.db.findOne(query);
        if (email) {
            await this.db.update(query, { $set: { starred: !email.starred } });
            return !email.starred;
        }
        return false;
    }

    async moveToFolder(id: string, folder: string, accountEmail?: string) {
        const query: any = { id };
        if (accountEmail) query.accountEmail = accountEmail;

        await this.db.update(query, { $set: { folder } });
    }

    async deleteEmail(id: string, accountEmail?: string) {
        const query: any = { id };
        if (accountEmail) query.accountEmail = accountEmail;

        // Soft-delete: keep the record so "Trash/Deleted" view works offline.
        await this.db.update(query, { $set: { folder: "trash" } });
    }

    // Search emails
    async searchEmails(query: string, accountEmail?: string, limit: number = 50): Promise<any[]> {
        const searchRegex = new RegExp(query, 'i');
        const dbQuery: any = {
            $or: [
                { subject: { $regex: searchRegex } },
                { 'from.name': { $regex: searchRegex } },
                { 'from.email': { $regex: searchRegex } },
                { text: { $regex: searchRegex } },
                { html: { $regex: searchRegex } },
            ],
        };

        if (accountEmail) {
            dbQuery.accountEmail = accountEmail;
        }

        return await this.db.find(dbQuery).sort({ date: -1 }).limit(limit);
    }

    // Advanced filter
    async filterEmails(filters: {
        accountEmail?: string;
        folder?: string;
        read?: boolean;
        starred?: boolean;
        hasAttachments?: boolean;
        dateFrom?: Date;
        dateTo?: Date;
        fromEmail?: string;
    }, limit: number = 50, skip: number = 0): Promise<any[]> {
        const query: any = {};

        if (filters.accountEmail) query.accountEmail = filters.accountEmail;
        if (filters.folder) query.folder = filters.folder;
        if (filters.read !== undefined) query.read = filters.read;
        if (filters.starred !== undefined) query.starred = filters.starred;
        if (filters.hasAttachments !== undefined) query.hasAttachments = filters.hasAttachments;
        if (filters.fromEmail) {
            query.$or = [
                { 'from.email': { $regex: new RegExp(filters.fromEmail, 'i') } },
            ];
        }

        if (filters.dateFrom || filters.dateTo) {
            query.date = {};
            if (filters.dateFrom) query.date.$gte = filters.dateFrom;
            if (filters.dateTo) query.date.$lte = filters.dateTo;
        }

        return await this.db.find(query).sort({ date: -1 }).skip(skip).limit(limit);
    }
}
