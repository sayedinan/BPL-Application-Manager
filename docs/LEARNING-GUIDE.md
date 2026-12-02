# Learning guide

For a new developer who can read basic Java and JavaScript but may not know
Spring, React, TypeScript or this project. First version, 2026-12-01.

Read it in order, with the code open. To find a name, use your editor's
"search in all files".

## 1. What the app does, and its words

Teams run applications on several servers. Watchtower lets permitted people see
whether each one is running, start and stop it, read its logs, and get alerts
when it changes. It records who did what.

| Word | Meaning here |
|---|---|
| **Application** | One program on a remote server that Watchtower manages. Older documents and skills may say "engine" |
| **Target server** | The computer where an application runs |
| **Start / stop / log script** | Shell commands saved for an application, run on its target server |
| **SSH** | The secure protocol used to run those commands remotely |
| **Health endpoint** | A web address where an application reports how it is doing. Watchtower uses it to decide online or offline |
| **Online / offline** | The current measured state, not what someone last clicked |
| **Role** | Sys.Admin, Admin or User; decides what a person may do |
| **Assigned application** | An application a User has been given access to |
| **Audit log** | The permanent record of actions and events |
| **External change** | An application went online or offline without a dashboard action |
| **Maintenance window** | A planned period when outside-change alerts are held back |
| **Flapping** | Switching online and offline repeatedly in a short time |

## 2. Run it

Follow [Run it on your computer](../README.md#run-it-on-your-computer) in the
README, sign in, and create a user of each role. Notice how the menu differs.
**Do not add a real server.**

## 3. The ideas you need

Each idea has a short piece of this project's code. Excerpts are shortened.

### Spring: you do not create the main objects yourself

Spring creates objects such as controllers and services and passes each one what
its constructor asks for. This is **dependency injection**.
From `ApplicationGroupController.java`:

```java
public ApplicationGroupController(
        AccessGuard accessGuard, AuditWriter auditWriter, ApplicationRepository applicationRepository) {
```

Nothing in your code calls this constructor to run the app; Spring does.
[Spring: introduction to beans](https://docs.spring.io/spring-framework/reference/core/beans/introduction.html)

### Spring: a controller turns web requests into method calls

```java
@RestController
@RequestMapping("/api/v1/applications/{id}/group")
public class ApplicationGroupController {
```

Lines starting with `@` are **annotations**. Spring reads them. Here they say:
this class handles requests for that address, and `{id}` is a changing part.
[Spring: controllers](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-controller.html)

### Spring Data JPA: a repository reads and writes the database

A **repository** is an interface. Spring writes its implementation. A query can
be written beside the method. From `ApplicationRepository.java`:

```java
@Query("select a.id from Application a")
List<Long> findAllIds();
```

The query uses Java class and field names (`Application`, `id`), not table names.
[Spring Data JPA](https://docs.spring.io/spring-data/jpa/reference/)

### TypeScript: JavaScript with types

From `frontend/src/lib/liveStream.ts`:

```ts
export interface StatusEvent {
  applicationId: number;
  online: boolean;
  transitionedAt: string;
}
```

This describes the shape of a message. The compiler checks your code against it.
It does **not** check what the server really sends.
[TypeScript: everyday types](https://www.typescriptlang.org/docs/handbook/2/everyday-types.html)

### React: components and state

A **component** is a function that returns what to show. **State** is data that,
when changed, makes React draw again. In `dashboard/useApplicationList.ts`, `setApps(list)`
saves the list of applications and the screen updates.
[React: quick start](https://react.dev/learn)

### React: effects

An **effect** runs code after React draws, often to connect to something. It may
return a cleanup function. `RequireAuth.tsx` needs no effect: it only chooses
what to draw. `AuthHydrator.tsx` uses one to load the signed-in user once.
[React: useEffect](https://react.dev/reference/react/useEffect)

### Tests

A test runs code and checks the result. The frontend uses
[Vitest](https://vitest.dev/guide/) with
[React Testing Library](https://testing-library.com/docs/react-testing-library/intro/),
which finds things on screen the way a user would, by label or button name.

## 4. Follow real requests

### 4a. Listing applications (start here)

1. **Screen.** `loadApplications` in `frontend/src/app/dashboard/useApplicationList.ts`:
   ```ts
   const list = await api.get<ApplicationSummary[]>(API.APPLICATIONS.LIST);
   setApps(list);
   ```
   `await` waits for the answer without freezing the page.
2. **Request.** `api.get` is in `frontend/src/api/client.ts`. It adds `/api/v1`,
   sends the session cookie and turns an error into `ApiError`.
3. **Checks.** Before your code runs, the server's filters check the request
   (see `SecurityConfig.java` and the sign-in flow in the
   [architecture guide](ARCHITECTURE.md#flow-sign-in-and-every-later-request)).
4. **Controller.** `ApplicationController.list` finds who is asking. Admins and
   Sys.Admins get every application; a User gets only assigned ones.
5. **Database.** `ApplicationRepository.findAllWithStatus` or
   `findAssignedWithStatus` joins each application with its current status.
6. **Answer.** The controller builds a list, Spring turns it into **JSON** (text
   data), and the screen shows it.

Notice: no server is contacted. The status was measured earlier.

**Check yourself:** which method would a User's request use, and why does it
join `UserApplicationAssignment`?

### 4b. Starting and stopping

Read the numbered steps in the
[architecture guide](ARCHITECTURE.md#flow-start-or-stop-an-application) beside
`run` in `StartStopFlow.java`. The permission check and the one-at-a-time lock
are just before it, in `ApplicationController.java`. Start at the button:
`handleStartStop` in `dashboard/useStartStop.ts`. Ask why each step is there:

| Step | What could go wrong without it |
|---|---|
| Permission check (`requireApplication`) | A User could control an application not assigned to them. Hiding a button does not stop a request |
| One action at a time (`exclusively`) | A start and a stop could overlap |
| Health monitoring required | The app could never confirm the result |
| `Idempotency-Key` | The same request, sent twice, could run the script twice |
| `expectAction` | The change would look like an outside event and raise a false alert |
| `pauseFor`, then `resumeFor` in `finally` | A status check could race the script. `finally` runs even after an error, so checks are not left paused |
| Wait for confirmed health | A script can succeed while the application fails to come up |
| Audit and notify at the end, with errors caught | A failed email must not report a successful start as failed |

Next, in `StatusPollingOrchestrator.java`, read `reconcile`. It saves a change,
tells browsers (`WebSocketBroadcast`), writes the audit entry and starts or stops
log polling. The browser receives it through `liveStream.ts`.

**Check yourself:** what happens if the start script succeeds but the health
endpoint stays down? (Look for `STATUS_CONFIRMATION_TIMEOUT`.)

## 5. Make a small change safely

1. Find the code. Search for the text you see on screen.
2. Find its test (`*.test.tsx` beside it, or under `backend/src/test/java`).
3. Make one small change.
4. Format your code ([commands](../README.md#formatting)) and run the tests
   ([commands](../README.md#tests-and-checks)).
5. Read your whole change before committing. If it changes setup or behaviour,
   update the documents.

Two rules that protect data: never edit a database migration that has run, and
never call `AuditWriter` inside a write transaction (see the
[architecture guide](ARCHITECTURE.md#audit-log)).

### Practice exercise

Do this on a copy or a practice branch, and do not commit it.

1. In `frontend/`, run `npx vitest run src/auth/LoginPage.test.tsx`. It passes.
2. In `src/auth/LoginPage.tsx`, find the line that shows `'Signing in…'` or
   `'Sign in'` on the button. Change only `'Sign in'` to `'Log in'`.
3. Run the test again. **`tells a blocked user to wait` fails**: it cannot find a
   button named "Sign in". The test noticed a change that users would see.
4. In `LoginPage.test.tsx`, change `{ name: 'Sign in' }` to `{ name: 'Log in' }`.
5. Run it again. It passes.
6. Run `npm test`, `npm run lint` and `npm run typecheck`.
7. Undo both changes in your editor. Check with `git status` that the two files
   are no longer listed.

Think about it: the heading still says "Sign in to Watchtower". Would a real
change be complete? Tests catch only what they check.

## 6. Common errors and where to look

Setup problems are in the
[README table](../README.md#when-something-goes-wrong).

| You see | Look at |
|---|---|
| `401` | Not signed in or the session ended. `client.ts` returns you to sign-in |
| `403` with `CSRF_REJECTED` | The request lacks `X-BPL-CSRF`; use `client.ts` |
| `403` with `PASSWORD_CHANGE_REQUIRED` | Change the password first |
| Another `403` | Role or assignment: `Rbac.java`, `AccessGuard.java` |
| `429` | Rate limit: the `ratelimit` folder |
| `503` with `DATABASE_BUSY` | A database write waited too long: `DB-OPERATIONS.md` (in `docs/`), Monitoring |
| An error with a `code` | Look it up in `ErrorCode.java`, then search for where it is used; responses are built mostly in `GlobalExceptionHandler.java` |
| A server crash | The backend terminal. Start at the first `ERROR`, then its `Caused by` lines |
| A frontend failure | The browser's developer tools: Console and Network |
