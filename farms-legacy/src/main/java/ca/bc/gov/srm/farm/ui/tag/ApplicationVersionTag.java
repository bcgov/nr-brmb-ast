/**
 * Copyright (c) 2026, B.C. Ministry of Agriculture and Food.
 * All rights reserved.
 */
package ca.bc.gov.srm.farm.ui.tag;

import ca.bc.gov.srm.farm.util.ApplicationVersionUtils;


/**
 * ApplicationVersionTag. Writes the application version shown in the screen footer:
 * the build TAG, without its release candidate suffix in production.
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

}
