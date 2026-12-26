# Open Compares

Search once and see the results from many shopping apps side by side, on your own phone.

Open Compares is an Android app that opens several marketplaces at once, such as Blinkit, Zepto, Instamart, Amazon and Flipkart, each in its own pane. One search runs on all of them. Every pane is a real browser session on your phone, so you can log in to each site and see the prices, offers and delivery times you would get in that site's own app, for your own location.

## Features

- **One search, every marketplace.** Pick which sites to show and search them all together.
- **Live, personal prices.** Each pane keeps its own login, cart and location.
- **Flexible layout.** Use one or two columns, adjust pane height and zoom, or open any pane fullscreen.
- **Custom marketplaces.** Add any site that has a search URL.
- **Shopping chat (optional, uses ChatGPT).** The app opens with "What do you want to buy?". Type your list, adjust it by chatting, and the app searches every site for each item in its own pane. It then shows what the whole list costs on each site, which items a site is missing, and the cheapest way to split the order.
- **Real totals with all charges.** After you confirm which sites to use, the app adds the items to each site's cart and reads its bill: delivery, handling, small-cart and platform fees, discounts and the amount to pay. It shows the cheapest site for the whole list and whether splitting the order could save money. A cart that also holds items not on the list isn't counted for cheapest, since its bill includes them. Nothing is ordered; you check out yourself in the site's pane, and "Remove what was added" takes the app's items back out.
- **Auto mode.** Turn it on above the message box and send your list: the app searches every site, fills each site's cart and reads the real bills in one go, with no confirm steps, ending on the cheapest site for the whole list. Sending a change to the list fills the carts again, taking out what the app put in for items you dropped. If a cart already has other items, you choose whether the app adds to them (that site's bill then isn't compared) or empties the cart first. Nothing is ordered.
- **Empty carts in one go.** "Empty carts" in Your sites (or under the real totals) opens each chosen site's cart and takes everything out, so you don't have to clear five carts by hand. It asks first, since it removes items you added on the site yourself too.
- **Site setup.** A "Your sites" card shows, for each marketplace, whether you're logged in and which address it delivers to, and warns when a site is only guessing your city or is set to another area. "Set up" opens the site with a checklist that ticks off as you log in and pick your address. Logging in is optional: a site you skip is still searched, just without your login, so you may miss your own offers. If a site asks you to log in during a search, it's left out of that search and the chat says which one.
- **One delivery location for every site.** Use your phone's location, or type an area or pincode once. When a site asks for your location, it gets that one.
- **Shop on the sites, no ChatGPT needed.** The Sites screen shows your sites side by side, each with your login and location. Search on each and compare the prices yourself. Setup offers this when ChatGPT isn't connected.
- **Compare with ChatGPT (optional).** Sign in with ChatGPT to use your own ChatGPT plan to find the same product across sites. The app then shows which site has the best value per unit, using the prices it read itself. AI requests run from your phone, for your own searches, and Open Compares never sees your ChatGPT password.

### Built-in marketplaces

Quick commerce: Instamart, Blinkit, Zepto, Amazon Now, Flipkart Minutes, JioMart.

Marketplaces and more: Amazon.in, Flipkart, Meesho, Myntra, Nykaa, Swiggy, Zomato, Croma, Reliance Digital, Ajio, BigBasket, Shoppers Stop, Google Shopping, eBay.

## Building

Requirements:

- Android Studio, or the Android SDK with platform 36
- JDK 17 or 21. Gradle 8.13 does not run on Java 25, which newer Android Studio versions bundle. Set Android Studio's Gradle JDK to 17 or 21, or set `JAVA_HOME` when building from the command line.

Build and install a debug build:

```
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Debug builds install as **OC Debug** (`com.opencompares.android.debug`), next to any release copy.

Run the unit tests:

```
./gradlew testDebugUnitTest
```

## Project layout

| Path | What it holds |
|---|---|
| `app/src/main/java/com/opencompares/android/` | Screen state, marketplace list, and WebView pane handling |
| `.../ui/` | Compose screens: the compare grid, panes, dialogs |
| `.../data/` | Saved settings, stored with DataStore |
| `.../prices/` | Reading prices from the panes, unit prices, and the ChatGPT comparison |
| `.../shopping/` | The shopping chat: list parsing, searching each site, matching, basket totals and carts |
| `app/src/main/assets/cart_actions.js`, `bill_reader.js` | Press ADD, + and − on a product's card, empty a cart page, and read its bill |
| `app/src/main/assets/price_extractor.js` | The script that finds product cards on any marketplace page |
| `.../chatgpt/` | Sign in with ChatGPT: OAuth, token storage, and model calls |

## Privacy

- Marketplace logins and cookies stay inside the app's browser panes on your phone. Nothing the app keeps goes into Android backups or is copied to a new phone.
- Location is used only to show your area and is passed only to the marketplace pages you open, when they ask for it. If you type an area instead, Android's geocoder looks it up (on most phones this is a Google service).
- To show whether you're logged in, the app checks only whether a site has a login token; it never reads or stores the token.
- If you sign in with ChatGPT, the tokens are encrypted on your phone and are never sent anywhere except OpenAI. AI requests use your own ChatGPT plan and count toward its limits. A comparison sends only the product names, pack sizes, prices, delivery times and stock shown in the prices list; it never sends page addresses, your location or your marketplace accounts. The shopping chat sends what you type, photos you choose to send, the same product details for the listings it found, and the items and bills of the carts the app has read. When a site's search results can't be read the usual way (the site changed its page), the text of those results is sent so ChatGPT can say which lines are which product; lines that look like an address or an account are left out, and at most one such request per site every 10 minutes. You can sign out at any time, which also ends the session at OpenAI.
- What the chat remembers about you (your household, brands you like, what you avoid or usually have at home) is kept on your phone, shown in the chat each time it changes with an Undo, and listed under Memory, where you can edit or delete it or turn memory off. While memory is on, it goes to ChatGPT with your messages; it is excluded from Android backups.
- Your chats are kept in the app's private storage on your phone so you can open them again under Past chats. They're excluded from Android backups, and you can delete any of them. Product photos aren't kept, only their links on the sites.
- The app only puts items in a site's cart after you confirm, and never places an order or opens payment.

## Contributing

Issues and pull requests are welcome. By contributing, you agree that your contribution is licensed under the GPL 3.0.

## License

Open Compares is free software, released under the [GNU General Public License v3.0](LICENSE). You may use, study, share and modify it. If you distribute a modified version, you must release its source under the same license.

Open Compares is an independent project. It is not affiliated with or endorsed by OpenAI or any of the marketplaces it displays. All trademarks belong to their owners.
