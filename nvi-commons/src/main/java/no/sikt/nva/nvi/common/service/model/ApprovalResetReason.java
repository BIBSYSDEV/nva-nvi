package no.sikt.nva.nvi.common.service.model;

public enum ApprovalResetReason {
  PREVIOUSLY_NOT_APPLICABLE(true),
  PUBLICATION_CHANNEL(true),
  INSTANCE_TYPE(true),
  CREATORS(false),
  POINTS(false),
  PUBLICATION_YEAR(true);

  private final boolean resetsAllApprovals;

  ApprovalResetReason(boolean resetsAllApprovals) {
    this.resetsAllApprovals = resetsAllApprovals;
  }

  public boolean resetsAllApprovals() {
    return resetsAllApprovals;
  }
}
