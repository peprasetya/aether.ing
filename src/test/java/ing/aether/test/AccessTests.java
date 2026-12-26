package ing.aether.test;

import static ing.aether.test.UnitTests.check;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;

import ing.aether.Aether;
import ing.aether.tools.ai.run.RunSession;
import ing.aether.web.Dispatcher;
import ing.aether.web.SessionStore;
import ing.aether.web.WebSession;

/** Who may sign in: the two lists of aether.json. The sign-in itself is tested in the browser (access.test.mjs). */
public class AccessTests
{
  // The settings are put in place directly: Aether.setProperties would write an aether.json here
  private static void with(Object[] administrators, Object[] allowed, Runnable test) throws Exception
  {
    Field data = Aether.class.getDeclaredField("data");
    data.setAccessible(true);
    Object before = data.get(null);
    Map<String, Object> settings = new HashMap<>();
    if (administrators != null) settings.put(Aether.PropAdmin, administrators);
    if (allowed != null) settings.put(Aether.PropAllowedUsers, allowed);
    data.set(null, settings);
    try { test.run(); }
    finally { data.set(null, before); }
  }

  public static void onlyThePeopleOnTheListsAreAllowed() throws Exception
  {
    with(new Object[] { "boss@example.org" }, new Object[] { "friend@example.org" }, () ->
    {
      check(Aether.isAllowed("boss@example.org"), "an administrator");
      check(Aether.isAllowed("friend@example.org"), "an allowed user");
      check(!Aether.isAllowed("stranger@example.org"), "somebody else");
      check(!Aether.isAllowed("friend@example.org.evil.example"), "an address that only begins the same");
      check(!Aether.isAllowed("afriend@example.org"), "an address that only ends the same");
      check(!Aether.isAllowed(""), "no address");
      check(!Aether.isAllowed(null), "an account without an address");
    });
  }

  public static void anEmptyListLetsInAdministratorsOnly() throws Exception
  {
    for (Object[] empty : new Object[][] { null, {} }) with(new Object[] { "boss@example.org" }, empty, () ->
    {
      check(Aether.isAllowed("boss@example.org"), "an administrator");
      check(!Aether.isAllowed("stranger@example.org"), "somebody else");
    });
    with(null, null, () -> check(!Aether.isAllowed("stranger@example.org"), "nobody is on any list"));
  }

  public static void capitalsAndSpacesInTheListDoNotMatter() throws Exception
  {
    with(new Object[] { " Boss@Example.org" }, new Object[] { "Friend@Example.ORG ", null, 7L }, () ->
    {
      check(Aether.isAllowed("boss@example.org"), "the administrator");
      check(Aether.isAllowed("friend@example.org"), "the user");
      check(Aether.isAllowed("FRIEND@example.org"), "the user as the provider may write it");
      check(!Aether.isAllowed("null"), "an empty entry is nobody");
    });
  }

  // A login from before a restart, or from before the address was taken off the list
  public static void aLoginThatIsNoLongerAllowedEndsAtItsNextRequest() throws Exception
  {
    WebSession friend = SessionStore.create(), visitor = SessionStore.create();
    friend.setAttribute(Aether.SessionEmail, "friend@example.org");
    friend.setAttribute(Aether.SessionAccountID, "unit|friend");
    String cookie = "aether_session=" + friend.getId();
    with(new Object[] { "boss@example.org" }, new Object[] { "friend@example.org" }, () -> check(SessionStore.find(cookie) == friend, "still allowed"));
    with(new Object[] { "boss@example.org" }, null, () ->
    {
      check(SessionStore.find(cookie) == null, "not any more");
      check(!SessionStore.alive(friend), "nobody who still holds the login can use it");
      check(SessionStore.find("aether_session=" + visitor.getId()) == visitor, "somebody who is not signed in may see the sign-in page");
    });
    with(new Object[] { "boss@example.org" }, new Object[] { "friend@example.org" }, () -> check(SessionStore.find(cookie) == null, "it does not come back with the address"));
  }

  private static boolean admin(WebSession session)
  {
    return Boolean.TRUE.equals(session.getAttribute(Aether.SessionAdmin));
  }

  // Somebody who may still sign in, but is an administrator no more: in the page that is open and in what the AI does for them
  public static void anAdministratorTakenOffTheListHasNoRightsLeft() throws Exception
  {
    Object[] everybody = { "boss@example.org", "deputy@example.org" };
    WebSession deputy = SessionStore.create();
    deputy.setAttribute(Aether.SessionEmail, "Deputy@example.org");
    check(!admin(SessionStore.create()), "somebody who is not signed in");
    deputy.setAttribute(Aether.SessionAccountID, "unit|deputy");
    // As in the logins an earlier version has stored
    deputy.setAttribute(Aether.SessionAdmin, Boolean.TRUE);
    RunSession[] run = new RunSession[1];
    with(everybody, everybody, () ->
    {
      run[0] = new RunSession("unit-run", deputy);
      check(admin(deputy), "an administrator");
      check(admin(run[0]), "the AI works for an administrator");
    });
    with(new Object[] { "boss@example.org" }, everybody, () ->
    {
      check(SessionStore.find("aether_session=" + deputy.getId()) == deputy, "still signed in");
      check(!admin(deputy), "no administrator any more");
      check(!admin(run[0]), "the AI works on, but not for an administrator");
      check(!admin(new RunSession("unit-run-2", deputy)), "nor does what it begins now");
    });
    with(everybody, null, () -> check(admin(deputy) && admin(run[0]), "back on the list, without signing in again"));
    with(null, everybody, () -> check(!admin(deputy), "nobody is an administrator"));
  }

  // Java's equalsIgnoreCase takes these for i and k: they are other addresses
  public static void lettersThatOnlyLookAlikeAreOthers() throws Exception
  {
    with(null, new Object[] { "nick@example.org", "\u0131da@example.org" }, () ->
    {
      check(!Aether.isAllowed("n\u0131ck@example.org"), "a Turkish i without its dot");
      check(!Aether.isAllowed("nic\u212a@example.org"), "the sign for kelvin");
      check(!Aether.isAllowed("ida@example.org"), "the other way round");
      check(Aether.isAllowed("\u0131da@example.org"), "written the same");
    });
  }

  // The page asks its server for the address it was opened under: under "//name/..." that would be the host "name",
  // and the script in the answer of that host would run with the login of whoever followed the link
  public static void anAddressWithTwoSlashesIsNoPage()
  {
    check(!Dispatcher.isCommand("//evil.example/x"), "a host in place of a command");
    check(!Dispatcher.isCommand("///evil.example/x"), "with one slash more");
    check(!Dispatcher.isCommand("//deleteitem/Projects/notes.md"), "a command in place of a host");
    check(Dispatcher.isCommand("/") && Dispatcher.isCommand("/read/Projects/notes.md"), "ordinary addresses are");
  }
}
