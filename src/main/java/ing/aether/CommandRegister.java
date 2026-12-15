package ing.aether;

import java.lang.annotation.*;

@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@Repeatable(CommandContainer.class)
public @interface CommandRegister
{
  String value();
  int accessType() default 0;
  boolean createSession() default true;
  boolean preventCache() default true;
  // The command changes something: Portal runs it only for a POST, which is how scriptlib.js sends every request.
  // A plain address (a link, a picture or a redirect on any page) cannot start it
  boolean postOnly() default false;
}
