package com.talentpipe.matching.scoring;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * Shared reader converting nullable PostgreSQL {@code TEXT[]} columns to immutable lists.
 */
public final class SqlTextArrays {

    private SqlTextArrays() {
        // utility
    }

    public static List<String> read(ResultSet rs, String column) throws SQLException {
        Array sqlArray = rs.getArray(column);
        if (sqlArray == null) {
            return List.of();
        }
        try {
            Object raw = sqlArray.getArray();
            if (raw instanceof String[] strings) {
                return Arrays.stream(strings).filter(Objects::nonNull).toList();
            }
            if (raw instanceof Object[] objects) {
                return Arrays.stream(objects).filter(Objects::nonNull).map(Object::toString).toList();
            }
            return List.of();
        } finally {
            sqlArray.free();
        }
    }
}
