package ing.aether.tools.google;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Map;
import ing.aether.tools.JSON;

public class Drive
{
  static final String APIDrive="https://www.googleapis.com/drive/v3/";
  static final String APIUpload="https://www.googleapis.com/upload/drive/v3/";
  
  private Token token=null;
  private final JSON json = new JSON();

  private int pageSize=1000;
  private String fileMeta="iconLink,thumbnailLink,id,description,fileExtension,mimeType,name,webContentLink,size,modifiedTime,md5Checksum,headRevisionId,trashed,capabilities,parents";
  
  public Drive(Token token)
  {
    this.token=token;
  }
  
  public void setPageSize(int pageSize)
  {
    this.pageSize=pageSize;
  }
  
  public void setFileMeta(String fileMeta)
  {
    this.fileMeta=fileMeta;
  }
  
  public String about()
  {
    return token.httpGet(APIDrive+"about?fields=*");
  }
  
  public String list(String query,String pageToken)
  {
    return token.httpGet(APIDrive+"files?pageSize="+pageSize+"&fields=nextPageToken,files("+fileMeta+")&supportsAllDrives=true&includeItemsFromAllDrives=true"+(pageToken==null?"":"&pageToken="+Token.encode(pageToken))+(query==null?"":"&q="+Token.encode(query)));
  }

  // Change feed: a position to start from, then everything that changed after it (TreeWatcher)
  public String changesStartToken()
  {
    return token.httpGet(APIDrive+"changes/startPageToken?supportsAllDrives=true");
  }

  public String changes(String pageToken)
  {
    return token.httpGet(APIDrive+"changes?pageToken="+Token.encode(pageToken)+"&pageSize=1000&includeRemoved=true&supportsAllDrives=true&includeItemsFromAllDrives=true&fields=nextPageToken,newStartPageToken,changes(fileId,removed,file(parents))");
  }

  public String listDrives(String pageToken)
  {
    return token.httpGet(APIDrive+"drives?pageSize=100&fields=nextPageToken,drives(id,name)"+(pageToken==null?"":"&pageToken="+pageToken));
  }
  
  public String getMetadata(String fileId)
  {
    return token.httpGet(APIDrive+"files/"+fileId+"?fields="+fileMeta+"&supportsAllDrives=true&includeItemsFromAllDrives=true");
  }

  // Why the last call of this thread returned null
  public String getProblem()
  {
    return token == null ? null : token.getProblem();
  }

  // A file's name and folder as Drive takes them; the name can hold anything, a quote too
  private String meta(String name, String mimeType, String parentId)
  {
    Map<String, Object> meta = new java.util.HashMap<>();
    meta.put("name", name);
    if (mimeType != null) meta.put("mimeType", mimeType);
    if (parentId != null) meta.put("parents", new Object[] { parentId });
    return json.toJSON(meta);
  }

  public String createFile(String name, String mimeType, String parentId)
  {
    String meta = meta(name, mimeType, parentId);
    return token.httpPost(APIDrive + "files?supportsAllDrives=true", meta, Token.ContentTypeJSON);
  }

  public String createFileWithContent(String name, String mimeType, String parentId, byte[] content)
  {
    String res = createFile(name, mimeType, parentId);
    if (res == null) return null;
    try {
        Map<String, Object> map = (Map<String, Object>) json.parse(new ing.aether.tools.JSON.ReaderSource(new java.io.StringReader(res)));
        String id = (String) map.get("id");
        if (id != null && content != null && upload(id, content, mimeType) == null)
        {
          // An empty file of that name would look like the stored one
          trash(id);
          return null;
        }
    } catch (Exception e) { e.printStackTrace(); return null; }
    return res;
  }

  public String mkdir(String name, String parentId)
  {
    return createFile(name, "application/vnd.google-apps.folder", parentId);
  }

  // Into Drive's trash, where the file can be taken back for 30 days. Drive's own delete call skips the trash
  public String trash(String fileId)
  {
    return token.httpPatch(APIDrive + "files/" + fileId + "?supportsAllDrives=true", "{\"trashed\":true}", Token.ContentTypeJSON);
  }

  public String rename(String fileId, String newName)
  {
    String meta = meta(newName, null, null);
    return token.httpPatch(APIDrive + "files/" + fileId + "?supportsAllDrives=true", meta, Token.ContentTypeJSON);
  }

  public String move(String fileId, String oldParentId, String newParentId)
  {
    return token.httpPatch(APIDrive + "files/" + fileId + "?supportsAllDrives=true&addParents=" + newParentId + "&removeParents=" + oldParentId, "{}", Token.ContentTypeJSON);
  }

  public String copy(String fileId, String newName, String parentId)
  {
    String meta = meta(newName, null, parentId);
    return token.httpPost(APIDrive + "files/" + fileId + "/copy?supportsAllDrives=true", meta, Token.ContentTypeJSON);
  }

  public InputStream download(String fileId) throws Exception
  {
    String url = APIDrive + "files/" + fileId + "?alt=media&supportsAllDrives=true";
    HttpURLConnection urlConn = Token.open(url);
    urlConn.setRequestMethod("GET");
    String bearer = token.getAccessToken();
    if (bearer != null) urlConn.setRequestProperty("Authorization", "Bearer " + bearer);
    return urlConn.getInputStream();
  }

  public InputStream download(String fileId, long offset, long length) throws Exception
  {
    String url = APIDrive + "files/" + fileId + "?alt=media&supportsAllDrives=true";
    HttpURLConnection urlConn = Token.open(url);
    urlConn.setRequestMethod("GET");
    String bearer = token.getAccessToken();
    if (bearer != null) urlConn.setRequestProperty("Authorization", "Bearer " + bearer);
    urlConn.setRequestProperty("Range", "bytes=" + offset + "-" + (offset + length - 1));
    return urlConn.getInputStream();
  }
  
  // Basic upload (small files)
  public String upload(String fileId, byte[] content, String mimeType)
  {
    return token.httpPatch(APIUpload + "files/" + fileId + "?uploadType=media&supportsAllDrives=true", content, mimeType);
  }

}
