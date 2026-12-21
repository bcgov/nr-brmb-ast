/**
 * Copyright (c) 2026, B.C. Ministry of Agriculture and Food.
 * All rights reserved.
 */
package ca.bc.gov.srm.farm.ui.tag;

import java.io.IOException;

import javax.servlet.jsp.JspException;
import javax.servlet.jsp.tagext.TagSupport;

import org.apache.commons.lang.StringEscapeUtils;

import ca.bc.gov.srm.farm.util.ApplicationVersionUtils;


/**
 * ApplicationVersionTag. Writes the application version shown in the screen footer:
 * the build TAG, without its release candidate suffix in production. In production the
 * version is wrapped in a span whose hover text is the full version, e.g. 3.2.0-rc.2,
 * so the exact build can be read off the screen. Other environments already show it.
 */
public class ApplicationVersionTag extends TextTagSupport {

  /** serialVersionUID. */
  private static final long serialVersionUID = 4185290715620847412L;

  /** Creates a new ApplicationVersionTag object. */
  public ApplicationVersionTag() {
    super();
  }

  @Override
  public String text() {
    return ApplicationVersionUtils.getDisplayVersion();
  }

  @Override
  public int doStartTag() throws JspException {
    String fullVersion = ApplicationVersionUtils.getFullVersionHint();

    if (fullVersion == null) {
      return super.doStartTag();
    }

    String version = text();

    try {
      pageContext.getOut().print("<span title=\"" + StringEscapeUtils.escapeHtml(fullVersion) + "\">"
          + StringEscapeUtils.escapeHtml(version) + "</span>");
      store(version);
    } catch (IOException e) {
      throw new JspException("Failed to create tag output:  " + e);
    }

    return TagSupport.SKIP_BODY;
  }

}
