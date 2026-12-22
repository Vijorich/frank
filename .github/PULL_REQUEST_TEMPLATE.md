## What and why

The area this changes and the reason for it. One paragraph, no code dumps.

## How it was tested

Commands run and their exit statuses (`compileDebugKotlin` green plus the tests
covering the touched area):

```
./gradlew ...
```

For UI changes: which Robolectric screen tests cover the touched screens, and
whether any testTag was added (never renamed).

## Checklist

- [ ] `./gradlew compileDebugKotlin` green
- [ ] Tests covering the change added/updated and green
- [ ] New user-facing strings added to BOTH `values/strings.xml` and
      `values-ru/strings.xml`
- [ ] No new animation code outside `ui/Motion.kt` / `nav/NavTransitions.kt`
      without a documented design decision
- [ ] No existing `testTag` renamed
- [ ] For entity changes: Room version bumped, migration added, new schema exported
