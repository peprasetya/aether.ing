package ing.aether.web;

import ing.aether.beans.BeanObject;

/** Writes one page ("/maintemplate.jsp", "/dynamic/tree.jsp", "/content/image.jsp") for a bean that has done its work. */
public interface Renderer
{
  void render(String page, BeanObject bean, WebRequest request, WebResponse response) throws Exception;
}
