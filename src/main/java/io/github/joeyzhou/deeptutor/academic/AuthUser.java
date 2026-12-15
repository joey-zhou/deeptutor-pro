package io.github.joeyzhou.deeptutor.academic;

public record AuthUser(
        Long userId,
        Long institutionId,
        String username,
        String displayName,
        RoleType role,
        AudienceType audienceType) {

    public boolean isChild() {
        return audienceType == AudienceType.AUDIENCE_CHILD;
    }

    public boolean isInstructorOrAdmin() {
        return role == RoleType.INSTITUTION_ADMIN || role == RoleType.INSTRUCTOR;
    }
}
