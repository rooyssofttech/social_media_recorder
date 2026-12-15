package com.example.screenrecorder.social;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.List;

/**
 * Manages multiple connected social media accounts (Facebook, YouTube, Twitter/X)
 * and tracks the default account used when going Live.
 */
public class SocialAccountManager {

    private static final String PREFS_NAME = "social_accounts_prefs";
    private static final String KEY_ACCOUNTS_JSON = "accounts_json";

    private final SharedPreferences prefs;

    public SocialAccountManager(Context context) {
        this.prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public synchronized List<SocialAccount> getAccounts() {
        List<SocialAccount> list = new ArrayList<>();
        String raw = prefs.getString(KEY_ACCOUNTS_JSON, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                list.add(SocialAccount.fromJson(arr.getJSONObject(i)));
            }
        } catch (JSONException ignored) {
        }
        return list;
    }

    private synchronized void saveAccounts(List<SocialAccount> accounts) {
        JSONArray arr = new JSONArray();
        for (SocialAccount acc : accounts) {
            try {
                arr.put(acc.toJson());
            } catch (JSONException ignored) {
            }
        }
        prefs.edit().putString(KEY_ACCOUNTS_JSON, arr.toString()).apply();
    }

    public synchronized void addOrUpdateAccount(SocialAccount account) {
        List<SocialAccount> accounts = getAccounts();
        if (accounts.isEmpty()) {
            account.isDefault = true;
        }
        if (account.isDefault) {
            for (SocialAccount existing : accounts) {
                existing.isDefault = false;
            }
        }
        boolean updated = false;
        for (int i = 0; i < accounts.size(); i++) {
            if (accounts.get(i).id.equals(account.id)) {
                accounts.set(i, account);
                updated = true;
                break;
            }
        }
        if (!updated) {
            accounts.add(account);
        }
        ensureOneDefault(accounts);
        saveAccounts(accounts);
    }

    public synchronized void removeAccount(String accountId) {
        List<SocialAccount> accounts = getAccounts();
        for (int i = 0; i < accounts.size(); i++) {
            if (accounts.get(i).id.equals(accountId)) {
                accounts.remove(i);
                break;
            }
        }
        ensureOneDefault(accounts);
        saveAccounts(accounts);
    }

    public synchronized void setDefaultAccount(String accountId) {
        List<SocialAccount> accounts = getAccounts();
        boolean found = false;
        for (SocialAccount acc : accounts) {
            boolean match = acc.id.equals(accountId);
            acc.isDefault = match;
            if (match) {
                found = true;
            }
        }
        if (!found) {
            ensureOneDefault(accounts);
        }
        saveAccounts(accounts);
    }

    public synchronized SocialAccount getDefaultAccount() {
        List<SocialAccount> accounts = getAccounts();
        for (SocialAccount acc : accounts) {
            if (acc.isDefault) {
                return acc;
            }
        }
        return accounts.isEmpty() ? null : accounts.get(0);
    }

    public synchronized int getAccountCount() {
        return getAccounts().size();
    }

    /**
     * Returns all connected accounts that have an RTMP stream key configured,
     * enabling simultaneous multi-platform live streaming (e.g., Facebook + YouTube at once).
     */
    public synchronized List<SocialAccount> getLiveStreamAccounts() {
        List<SocialAccount> result = new ArrayList<>();
        for (SocialAccount acc : getAccounts()) {
            if (acc.hasStreamKey()) {
                result.add(acc);
            }
        }
        return result;
    }

    private void ensureOneDefault(List<SocialAccount> accounts) {
        if (accounts.isEmpty()) {
            return;
        }
        for (SocialAccount acc : accounts) {
            if (acc.isDefault) {
                return;
            }
        }
        accounts.get(0).isDefault = true;
    }
}
