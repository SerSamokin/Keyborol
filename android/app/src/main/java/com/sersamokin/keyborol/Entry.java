package com.sersamokin.keyborol;

public class Entry {
    public String title;
    public String username;
    public String password;
    public boolean used;
    public boolean lastUsed;
    public int useCount;

    public Entry() {
    }

    public Entry(String title, String username, String password) {
        this.title = title;
        this.username = username;
        this.password = password;
    }

    @Override
    public String toString() {
        String t = title == null ? "" : title;
        return (used ? "✓ " : (lastUsed ? "▶ " : "")) + t
                + " (" + (password == null ? 0 : password.length()) + " симв.)";
    }
}
