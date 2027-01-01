# AnkiGlasses

An Android flashcard review companion for AnkiDroid and Even G2 glasses. Review on your phone or in the glasses, and use the phone's buttons or an optional Even R1 ring. AnkiDroid still schedules the cards; use AnkiDroid or desktop Anki to edit notes.

## Download

- [AnkiGlasses APK (v1.0.1, debug build)](https://github.com/reed-wei/AnkiGlasses/releases/download/v1.0.1/AnkiGlasses.apk)
- **APK SHA-256:** `68025845ece8cd4f3e7a820dcbb03c43cab588894cb88e1a1043ba2d90332cd2`

The [weekly APK workflow](https://github.com/reed-wei/AnkiGlasses/actions/workflows/weekly-apk.yml) runs on Mondays and can also be started manually. It publishes a new patch version only when application sources or build inputs change, then updates the download link and SHA-256 above. Documentation-only changes do not trigger a new APK.

For maintainers: set the `ANKIGLASSES_KEYSTORE_BASE64` repository Actions secret to the Base64-encoded original v1.0 Android debug keystore. The workflow verifies the original signing certificate so existing installations can update in place. Do not commit the keystore.

## AnkiDroid requirement

To use **Undo** and **card media playback** (including audio and local images), install the [AnkiDroid fork linked here](https://github.com/reed-wei/Anki-Android#about-this-fork). Official AnkiDroid does not provide the external Undo and read-only media endpoints that AnkiGlasses uses. After installing the fork, grant AnkiGlasses access to the card database and collection media.

The fork uses a different signing key and cannot replace official AnkiDroid in place. Back up your collection before switching builds.

## App walkthrough

| Demo 1 — Phone app | Demo 2 — Even G2 |
| :---: | :---: |
| https://github.com/user-attachments/assets/84596616-a0cb-4f7f-a2fb-0b6be5ad5052 | https://github.com/user-attachments/assets/1ce8581e-0cb6-494a-b430-2522c919c190 |

| Landing / Setup | Decks | Answer |
| :---: | :---: | :---: |
| <img src="docs/media/landing.jpg" width="240" alt="Landing screen showing AnkiDroid permissions and Even G2 connection status"> | <img src="docs/media/decks.jpg" width="240" alt="Deck picker with new, learning, and due counts and a preview of the glasses display"> | <img src="docs/media/answer.jpg" width="240" alt="Answer screen with card content, audio playback, and four rating buttons"> |

### Landing / Setup

Grant AnkiDroid deck and media access, then tap **Continue to decks**. To review in the glasses, tap **Find Even G2** and grant Bluetooth permission when prompted. The setup page shows the connection status and recent disconnect or recovery details. Both the glasses and an external controller are optional for phone-only review.

### Decks

The deck list shows **New**, **Learn**, and **Due** counts from AnkiDroid. Tap a deck on the phone, or use **Move up** / **Move down** and then **Select** to open the highlighted deck. **Sync** requests a sync in AnkiDroid, **Vol + / −** adjusts media volume, **Light + / −** adjusts glasses brightness, and **Exit** closes AnkiGlasses and disconnects the glasses.

### Question and Answer

Read the card on the **Question** page and choose **Flip** to reveal the **Answer**. Then choose **Again**, **Hard**, **Good**, or **Easy**; the intervals shown next to the ratings come from AnkiDroid. The phone shows the formatted card, while the green preview shows how the content and controls are laid out in the glasses.

Use **Replay audio** or an inline play button to hear card audio. Some templates offer **Show Front Content** to expand the question on the phone. Use **Scroll up / down** for longer cards, **Zoom** to magnify the glasses view, and **Decks** to return to the deck list.

> **Undo** uses AnkiDroid's shared undo history. Don't review, edit, or switch decks in AnkiDroid while reviewing in AnkiGlasses, or Undo may revert an AnkiDroid action instead of your last rating.

### Even R1 controls

By default, **Scroll Top** moves to the previous action, **Scroll Bottom** moves to the next action, and **Double Click** runs the action marked by the triangle (`▶`). On the Decks page, scrolling the ring moves between actions, not between deck rows directly: run **Move up** or **Move down** to change the selected deck. Open **AnkiGlasses → Settings** on the phone to customize controller mappings for each page.

To keep the phone screen dark while reviewing in the glasses, tap **Dim mode** and leave the phone unlocked. To return to the review screen, double-tap the dark overlay and slide to exit Dim mode.
