# Importing interactions

Bondwidth logs calls on its own, but conversations on other channels (chat
apps, email, meeting in person) only reach a bond's timeline when you add them.
If you can export them, you can add them in bulk from a JSON file.

The import is **additive**: it adds timeline entries to bonds that already
exist and never edits, replaces or removes anything (unlike restoring a
backup). Bondwidth has no network access, so the file has to reach the phone
some other way: a download, a USB copy, or a sync app such as Syncthing.

## Two ways in

- **Settings → Backup & restore → Import interactions → Choose file.** Also
  opening or sharing a `.json` file to Bondwidth from another app. You see how
  many entries would be added, to how many bonds, and what would be skipped;
  nothing is written until you tap **Add**.
- **Interactions folder** on the same screen. Pick a folder once; every `.json`
  file placed in it is imported each time Bondwidth opens, then renamed to
  `.json.imported`. Files that can't be read stay as they are, and the screen
  shows the last result.

## File format (version 1)

```json
{
  "version": 1,
  "source": "Chat export",
  "interactions": [
    {
      "externalId": "chat:4f1c2a",
      "match": { "phone": "+15550100001" },
      "occurredAt": 1767225600000,
      "type": "MESSAGE",
      "note": "Planned the weekend",
      "countsAsContact": true
    }
  ]
}
```

| Field | Required | Meaning |
|---|---|---|
| `version` | yes | Format version. Files newer than the app understands are refused. |
| `source` | no | Shown on the review screen. |
| `externalId` | yes | Stable, unique id from the source (at most 256 characters). Re-importing an id that is already there adds nothing, so the same file can be imported twice safely. |
| `match` | yes | How to find the bond; see below. |
| `occurredAt` | yes | Epoch milliseconds. Dates more than a day in the future are rejected. |
| `type` | yes | `MESSAGE`, `MEET`, `CALL` or `OTHER`. Prefer the call log for phone calls: imported `CALL` entries are not matched against it. |
| `note` | no | Shown on the timeline (cut at 2,000 characters). |
| `countsAsContact` | no | Default `true`. `false` keeps the entry on the timeline without resetting the bond's check-in clock (e.g. a message you sent that got no answer). |

`match` may hold any of these, tried in this order; the first one that points
at **exactly one** active bond wins:

1. `personUuid`: the bond's `uuid` from a Bondwidth backup.
2. `contactLookupKey`: the linked contact's lookup key.
3. `phone`: any of the bond's numbers (formatting and country prefix don't matter).
4. `displayName`: the bond's name, ignoring case and extra spaces.

Interactions that match no bond, or more than one, are skipped and counted as
unmatched. Bondwidth never creates a bond from an import. Archived bonds are
not matched. Unknown fields are ignored. Files are limited to 5 MB and 20,000
interactions.

Imported entries behave like ones you logged by hand: you can edit or delete
them, and they are part of your backups. A deleted entry comes back if you
import the same file again.
