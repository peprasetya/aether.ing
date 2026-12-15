package ing.aether.web;

import ing.aether.beans.BeanObject;

/** One page. The classes of ing.aether.pages implement it; build.sh makes them from the *.jsp files (buildtools/PageCompiler.java). */
public interface Page
{
  void render(BeanObject bean, WebRequest request, WebResponse response, PageOut out) throws Exception;
}
