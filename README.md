# cart

The lists of things to buy: Groceries, Apartment, Gifts, and any others you start.

It runs at `cart.<your domain>`, behind the sign-in of [auth-core](https://github.com/<owner>/auth-core).

Who may do what: the owner everything; anyone else only what the sign-in service gives them. Any `cart:`
privilege opens the page; `cart:view` reads the lists and their photos, `cart:edit` makes every change.
Someone holding no `cart:` privilege sees a "no access" page. The manifest and icons stay public. Care adds
to the lists by passing on the login of the person using it, so Cart checks that login like any other visit.

## What it does

- **Lists** are the tabs along the bottom of a phone's screen (under the name with a mouse), each with its own colour
  and a count of what is still to buy. **All** shows every list at once, each under its own name, for a walk through a
  shop. A list can be renamed (in place), recoloured or deleted at the bottom of its page, and put in order by holding
  its tab and dragging it; **+ List** starts a new one.
- **Ticking** an item marks it bought: it slides down into **Bought**, one grouped list, newest first, fading a little
  the further down.
  Ticking it again puts it back on the list. Nothing bought is thrown away: it is what the add field suggests from.
  In **All**, a bought item takes the colour of its leftmost list and names its lists only when it is on several.
- **Buy again:** a list shows up to eight buttons above Bought with what it is bought most (twice or more); one tap puts
  that thing back on the list.
- **Adding** happens in the field at the bottom of a phone screen, just above the list tabs, and at the top on a
  computer, under the tabs. On All it fades out in place (there is no list to add to) and the tabs stay where they are. It suggests everything written before, in any list, as you type, the most often bought first. With the
  field empty it offers what that list is bought most ("Buy again"). Adding something still to buy on another list
  puts that same item on this list too. Adding something bought before removes the older one, so there is never a
  second "Bread"; its note, photo and the count of how often it was bought carry over.
- **One item, several lists:** an item can be on more than one list and shows on each (in **All**, under each of
  them). It is still one item: ticking it marks it bought everywhere.
- **Tapping** an item opens it: a note (a size, a brand, which one), shown in full as text with its links tappable and
  written with **Add note** / **Edit note**; an optional photo (the camera at the right of its lists adds or
  replaces it, the cross on its corner removes it), which lists it is on (tap one to add or remove it), rename,
  delete. Closed, a tiny mark after the name says there is a note or a photo.
- **Swiping** sideways anywhere but on an item turns to the next or previous list, in tab order; the page follows the
  finger and slides, as it does when a tab is tapped.
- **Holding** an item still to buy picks it up; drag it to put it in order.
- **Swiping** any item to the left uncovers a round delete button, as on the iPhone; a long swipe, past
  about half the card, deletes it straight away. A tap anywhere else slides it shut again.
- Ticking off and unticking within ten minutes counts as a slip, not as a purchase.

A brand-new database starts empty, or with the lists in the file `cart.starter-list` names (the format is in
`StarterList.java`; `src/test/resources/test-lists.txt` is an example). That happens once: emptying the lists later
does not bring them back.

## How it works

A Spring Boot service (Java 25) serving a plain web page that installs as a home-screen app. The lists
are in PostgreSQL. Photos are shrunk by the page before upload (long side 1600 pixels, JPEG) and stored
as files in `./data/photos`. Every login is checked with the sign-in service (osmosis-auth); Care, the
routine app, adds to a "Care" list through the same API the page uses.

## Running

Java 25 and Spring Boot 4, with auth-core and version-core as submodules
(`git clone --recurse-submodules`). Build with `./gradlew clean build --parallel`; tests use an in-memory database. To start it, give it a PostgreSQL database and the settings below,
then run `java -jar build/libs/cart-1.0.0.jar`. Signing in needs osmosis-auth running too; its README
shows how to run the sign-in and the apps on one machine.

Settings, as environment variables:

| Setting | What it is |
|---|---|
| `BASE_DOMAIN` | Your domain; the sign-in page is `auth.<domain>` |
| `CART_DB_URL` | PostgreSQL address (default `jdbc:postgresql://localhost:5432/cart`) |
| `CART_DB_USER`, `CART_DB_PASSWORD` | Its login (user default `cart`) |
| `CART_STARTER_LIST` | Optional: lists for a brand-new database, e.g. `file:/srv/cart/lists.txt` |
| `CART_PHOTOS_DIR` | Where photos go (default `./data/photos`) |
| `OSMOSIS_AUTH_URL` | Optional: where the sign-in page is, when not at `https://auth.<domain>/` |

There is no signing key or owner name to set: every login is checked by asking the sign-in service on the same
machine (`127.0.0.1:8209`).

The app listens on 127.0.0.1:8280 with its health check on 8281; put a web server with TLS in front.
Pushes to `master` build a release.

## Licence

MIT, see LICENSE.
