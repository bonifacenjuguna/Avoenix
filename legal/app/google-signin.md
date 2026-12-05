---
title: Google Sign-In
summary: What happens when you sign in with Google.
group: Third parties
order: 2
version: 1.0
updated: 2026-11-30
---
# Google Sign-In

Signing in with Google is optional. It uses Android's Credential Manager and Google Play services.

## What happens

1. Your phone asks Google to sign you in with a Google account on the phone.
2. Google returns a signed ID token.
3. Avoenix checks the token **on your phone** against Google's published signing keys, the issuer, the audience, the expiry and a fresh random nonce.
4. Avoenix keeps only your stable Google user ID and the time you linked it, then discards the token.

## What Avoenix does not do

It does not read your email, contacts, Drive, calendar or any other Google data. It does not store your Google email or photo. It does not ask Google for extra access.

## Google's role

Google processes the sign-in under its own Privacy Policy and Terms. Google may show you its own consent screen. To remove the connection from Google's side, revoke Avoenix in your Google Account security settings.

## Your choices

You can unlink Google in Settings, then Account, as long as another sign-in method remains. See [Account and sign-in data](/account-data).
