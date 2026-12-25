package com.ddf.boot.common.alarm.rule.tablescan;

import cn.hutool.core.collection.CollUtil;
import com.ddf.boot.common.api.util.DateUtils;
import com.ddf.boot.common.api.util.PatternUtil;
import jakarta.annotation.PostConstruct;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.core.env.Environment;

/**
 * <p>description</p >
 *
 * @author rebot
 * @version 1.0
 * @since 2024/06/03 16:50
 */
@Slf4j
public class TableScan {

    /**
     * 匹配建表语句中自增起始值的部分
     */
    private static final String AUTO_INCREMENT_REGEX = "AUTO_INCREMENT=\\d+";

    /**
     * 重置后的自增起始值
     */
    private static final String AUTO_INCREMENT_RESET = " AUTO_INCREMENT=1 ";

    private final Environment environment;

    private final DataSourceProperties dataSourceProperties;

    private final TableNotify tableNotify;

    private final DataSource dataSource;

    public TableScan(Environment environment, Optional<DataSourceProperties> dataSourceProperties,
            Optional<TableNotify> tableNotify, Optional<DataSource> dataSource) {
        this.environment = environment;
        this.dataSourceProperties = dataSourceProperties.orElse(null);
        this.tableNotify = tableNotify.orElse(null);
        this.dataSource = dataSource.orElse(null);
    }

    @PostConstruct
    public void scan() {
        // 没有数据源对象
        if (Objects.isNull(dataSource)) {
            return;
        }
        Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "table-scan-notify");
            t.setDaemon(true);
            return t;
        }).scheduleAtFixedRate(() -> {
            try {
                doScan();
            } catch (Exception e) {
                log.error("分表扫描告警-处理失败", e);
            }
        }, 0, 1, TimeUnit.DAYS);
    }

    private void doScan() {
        // 分表扫描优先走 shardingsphere 配置的连接信息，否则退回标准 DataSource 配置
        String url = resolveDatabaseUrl();
        if (StringUtils.isBlank(url)) {
            log.warn("分表扫描告警-未获取到数据库连接信息");
            return;
        }

        final String databaseName = PatternUtil.extractDatabaseName(url);
        final List<String> tables = listTables(databaseName);
        final LocalDateTime now = LocalDateTime.now();
        // 当月分表结尾形式
        final String currentMonthSuffix = "_" + DateUtils.formatYearMonth(now);
        // 下个月分表结尾形式
        final String nextMonthSuffix = "_" + DateUtils.formatYearMonth(now.plusMonths(1));
        // 校验当月与下月同名分表的结构一致性（表都存在时也可能结构漂移）
        scanExistingTableSchemas(url, databaseName, new HashSet<>(tables), currentMonthSuffix, nextMonthSuffix);
        // 下个月不存在的表
        final List<String> nextMonthNotExistTables = findNextMonthNotExistTables(tables, currentMonthSuffix,
                nextMonthSuffix);
        if (CollUtil.isEmpty(nextMonthNotExistTables)) {
            return;
        }
        log.error("分表扫描告警-不存在的表有: {}", nextMonthNotExistTables);
        if (tableNotify != null) {
            final TableNotExistNotifyInfo info = new TableNotExistNotifyInfo();
            info.setUrl(url);
            info.setDatabase(databaseName);
            info.setCurrentMonthSuffix(currentMonthSuffix);
            info.setNextMonthSuffix(nextMonthSuffix);
            info.setNextMonthNotExistTables(nextMonthNotExistTables);
            tableNotify.notifyNotExistTables(info);
        }
        // 自动执行建表语句
        if (dataSource != null) {
            createMissingTables(url, databaseName, currentMonthSuffix, nextMonthSuffix, nextMonthNotExistTables);
        }
    }

    private String resolveDatabaseUrl() {
        return StringUtils.defaultIfBlank(environment.getProperty("spring.shardingsphere.datasource.master.url"),
                dataSourceProperties != null ? dataSourceProperties.getUrl() : null);
    }

    private List<String> listTables(String databaseName) {
        final List<String> tables = new ArrayList<>();
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metaData = connection.getMetaData();
            try (ResultSet tablesSet = metaData.getTables(databaseName, null, null, new String[] {"TABLE"})) {
                while (tablesSet.next()) {
                    tables.add(tablesSet.getString("TABLE_NAME"));
                }
            }
        } catch (SQLException e) {
            log.error("分表扫描告警-扫描表失败", e);
        }
        return tables;
    }

    private List<String> findNextMonthNotExistTables(List<String> tables, String currentMonthSuffix,
            String nextMonthSuffix) {
        final List<String> nextMonthNotExistTables = new ArrayList<>();
        for (String table : tables) {
            if (table.endsWith(currentMonthSuffix)) {
                String baseTableName = table.substring(0, table.length() - currentMonthSuffix.length());
                if (!tables.contains(baseTableName + nextMonthSuffix)) {
                    nextMonthNotExistTables.add(table);
                }
            }
        }
        return nextMonthNotExistTables;
    }

    private void createMissingTables(String url, String databaseName, String currentMonthSuffix, String nextMonthSuffix,
            List<String> nextMonthNotExistTables) {
        try (Connection conn = dataSource.getConnection()) {
            for (String table : nextMonthNotExistTables) {
                createMissingTable(conn, url, databaseName, table, currentMonthSuffix, nextMonthSuffix);
            }
        } catch (SQLException e) {
            log.error("分表扫描告警-获取数据源失败", e);
        }
    }

    private void createMissingTable(Connection conn, String url, String databaseName, String table,
            String currentMonthSuffix, String nextMonthSuffix) throws SQLException {
        String sql = "SHOW CREATE TABLE " + table;
        log.info("分表扫描告警-查询表结构语句, table = {}, sql = {}", table, sql);
        String createTableSql;
        try (PreparedStatement ps = conn.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            if (!rs.next()) {
                log.info("分表扫描告警-查询表结构失败, table = {}, sql = {}", table, sql);
                return;
            }
            // 这个表名是本月的表，比如7月份的表不存在，提示的是以6月份为基准的，因此表结构也是6月份的
            createTableSql = rs.getString(2);
        }
        // 将建表语句中的表名替换为下一个月的，并且重置自增开始值
        final String nextMonthTableName = table.replace(currentMonthSuffix, nextMonthSuffix);
        createTableSql = createTableSql.replace(table, nextMonthTableName);
        createTableSql = createTableSql.replaceAll(AUTO_INCREMENT_REGEX, AUTO_INCREMENT_RESET);
        String errorMsg = "";
        try (Statement createStatement = conn.createStatement()) {
            createStatement.executeUpdate(createTableSql);
        } catch (Exception e) {
            log.error("分表扫描告警-自动创建表失败, url = {}, createTableSql = {}", url, createTableSql, e);
            errorMsg = StringUtils.defaultIfBlank(e.getMessage(), "创建失败");
        }

        final TableAutoCreateNotifyInfo info = new TableAutoCreateNotifyInfo();
        info.setUrl(url);
        info.setDatabase(databaseName);
        info.setCurrentMonthTableName(table);
        info.setNextMonthTableName(nextMonthTableName);
        info.setCreateTableSql(createTableSql);
        sql = "SHOW CREATE TABLE " + nextMonthTableName;
        try (PreparedStatement ps2 = conn.prepareStatement(sql); ResultSet rs2 = ps2.executeQuery()) {
            if (rs2.next()) {
                info.setShowCreateTableSql(rs2.getString(2));
            } else {
                info.setShowCreateTableSql("");
            }
        }
        info.setErrorMsg(errorMsg);
        if (tableNotify != null) {
            tableNotify.notifyAuthCreateTable(info);
        }
    }

    /**
     * 扫描表结构一致性，存在差异时触发告警：
     * <ul>
     *     <li>基础表（不带月份后缀）vs 当月分表：基础表是生成数据库字段等场景的基准，结构不能失真；</li>
     *     <li>当月分表 vs 下月分表：表都存在时也可能结构漂移。</li>
     * </ul>
     *
     * @param url 数据库连接
     * @param databaseName 数据库名
     * @param tables 表名集合
     * @param currentMonthSuffix 当月分表后缀
     * @param nextMonthSuffix 下月分表后缀
     */
    void scanExistingTableSchemas(String url, String databaseName, Set<String> tables,
            String currentMonthSuffix, String nextMonthSuffix) {
        if (tableNotify == null) {
            return;
        }
        // 整个扫描共用一条连接，避免每张表都向连接池借还连接；通知在连接释放后再发送，阻塞的 HTTP 调用不占用数据库连接
        List<TableSchemaMismatchNotifyInfo> alerts = new ArrayList<>();
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metaData = connection.getMetaData();
            for (String currentMonthTable : tables) {
                if (!currentMonthTable.endsWith(currentMonthSuffix)) {
                    continue;
                }
                String baseTableName = currentMonthTable.substring(
                        0, currentMonthTable.length() - currentMonthSuffix.length());
                // 基础表与当月分表的结构一致性
                if (tables.contains(baseTableName)) {
                    collectMismatch(alerts, metaData, databaseName, url, baseTableName, currentMonthTable);
                }
                // 当月分表与下月分表的结构一致性
                String nextMonthTable = baseTableName + nextMonthSuffix;
                if (tables.contains(nextMonthTable)) {
                    collectMismatch(alerts, metaData, databaseName, url, currentMonthTable, nextMonthTable);
                }
            }
        } catch (SQLException | RuntimeException e) {
            log.error("分表扫描告警-获取数据库连接失败, url = {}, database = {}", url, databaseName, e);
        }
        // 全部差异表合并为一条通知下发：逐表发送会撞上机器人限流，
        // 反而在最需要告警的大面积漂移场景把消息丢掉
        tableNotify.notifySchemaMismatch(alerts);
    }

    /**
     * 比较两张表的字段结构，存在差异时收集一条告警信息
     */
    private void collectMismatch(List<TableSchemaMismatchNotifyInfo> alerts, DatabaseMetaData metaData,
            String databaseName, String url, String leftTable, String rightTable) {
        try {
            TableSchemaDifference difference = TableSchemaDifference.compare(
                    readColumns(metaData, databaseName, leftTable),
                    readColumns(metaData, databaseName, rightTable));
            if (difference.hasDifference()) {
                TableSchemaMismatchNotifyInfo info = new TableSchemaMismatchNotifyInfo();
                info.setUrl(url);
                info.setDatabase(databaseName);
                info.setLeftTableName(leftTable);
                info.setRightTableName(rightTable);
                info.setDifference(difference);
                alerts.add(info);
            }
        } catch (SQLException | RuntimeException e) {
            log.error("分表扫描告警-读取表结构失败, url = {}, database = {}, leftTable = {}, rightTable = {}",
                    url, databaseName, leftTable, rightTable, e);
        }
    }

    static List<TableColumnDefinition> readColumns(DatabaseMetaData metaData, String databaseName, String tableName)
            throws SQLException {
        List<TableColumnDefinition> columns = new ArrayList<>();
        try (ResultSet rs = metaData.getColumns(databaseName, null, tableName, null)) {
            while (rs.next()) {
                // '_' 在 JDBC 的 tableNamePattern 中是单字符通配符，分表名必含 '_'，
                // 需按 TABLE_NAME 精确过滤，避免把同名前缀的其它表的列合并进来造成误报
                if (!tableName.equalsIgnoreCase(rs.getString("TABLE_NAME"))) {
                    continue;
                }
                // 部分驱动（如 PostgreSQL）下 catalog 参数不会真正限制结果集，可能混入其它 schema 的同名列，
                // 导致字段重复、结构比较报错。这里同时校验 TABLE_CAT，驱动不返回该列时按 null 跳过校验
                final String catalog = rs.getString("TABLE_CAT");
                if (catalog != null && !catalog.equalsIgnoreCase(databaseName)) {
                    continue;
                }
                columns.add(new TableColumnDefinition(
                        rs.getString("COLUMN_NAME"),
                        rs.getInt("DATA_TYPE"),
                        rs.getString("TYPE_NAME"),
                        rs.getInt("COLUMN_SIZE"),
                        rs.getInt("DECIMAL_DIGITS"),
                        rs.getInt("NULLABLE") != DatabaseMetaData.columnNoNulls,
                        rs.getString("COLUMN_DEF"),
                        "YES".equalsIgnoreCase(rs.getString("IS_AUTOINCREMENT"))));
            }
        }
        return columns;
    }
}
