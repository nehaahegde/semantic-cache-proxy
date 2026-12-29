# Demo websites for SemCache

Three small websites with their own data files, ready to use with your SemCache proxy.

| Folder | Website | Site id | Port to serve it on |
|---|---|---|---|
| `college` | Greenfield Institute of Technology | `college` | 5501 |
| `hospital` | CareWell Multispeciality Hospital | `hospital` | 5502 |
| `shop` | TrendNest Online Store | `shop` | 5503 |

Each folder has:
- `site/` - the website (HTML, CSS, JS). The chat bubble and the savings popup are already added at the bottom of every page.
- `data/` - the files you upload to the admin page (`faq.txt`, a `.csv` table, `policies.md`).
- `test_questions.txt` - questions to try, including reworded pairs, trap pairs and off-topic questions.

All names, prices, phone numbers and e-mails are fictional.

## Steps (Windows)

1. **Extract** this zip to `C:\` so you get `C:\demo-websites`.
2. **Start the proxy**: double-click `start-semcache` in `C:\semcache-proxy` and wait for `SemCache ready:`.
3. **Upload the data** (once per website; it is saved):
   - Open `http://localhost:8080/kb-admin.html`
   - Site id: `college`, Website name: `Greenfield Institute of Technology`
   - Keep "Files - detect type from the file name", click **Choose file(s)**, open `C:\demo-websites\college\data`, select all three files (Ctrl+A) and click **Upload**.
   - Wait until "Example questions" in the table stops saying "preparing" (it is optional).
   - Repeat with `hospital` / `CareWell Multispeciality Hospital` and `shop` / `TrendNest Online Store`.
4. **Open a website**: in a new black window run
   ```
   cd C:\demo-websites\college\site
   python -m http.server 5501
   ```
   then open `http://localhost:5501` and click the chat bubble. (Use 5502 and 5503 for the others, each in its own window.)
5. **Try the questions** in `test_questions.txt`.

## If the chat bubble does not answer
- The script lines at the bottom of each page must use the full address `http://localhost:8080/semcache-chatbot.js`. If the page loads the script from its own folder, the bubble will talk to the wrong server.
- `data-site` must be exactly the site id you uploaded under (lowercase).
- Check `http://localhost:8080/kb/sites` shows your site with a number of chunks.
- The message under the bubble tells the cause: "Unknown site, or no data uploaded yet" = wrong site id; "Could not reach the assistant" = proxy not running or wrong address; "temporarily unavailable" = the AI provider call failed (check the Groq key).
- Remove `data-debug="true"` from the script line to hide the technical line under answers.
