package io.github.muzachio.moneytrail.groups.internal;

import java.util.UUID;

/**
 * A category a group's members created for its expenses (#132, ADR-0016), a row of {@code
 * group_categories}.
 *
 * @param icon its name in the API's {@code CategoryIcon}
 */
record OwnCategory(UUID id, UUID groupId, String name, String icon, boolean archived) {}
