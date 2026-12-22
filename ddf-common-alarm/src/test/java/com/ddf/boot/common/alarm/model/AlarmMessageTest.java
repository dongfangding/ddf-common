package com.ddf.boot.common.alarm.model;

import com.ddf.boot.common.alarm.enums.AlarmLevel;
import com.ddf.boot.common.alarm.enums.AlarmScene;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link AlarmMessage} 领域模型测试。
 */
class AlarmMessageTest {

    @Test
    void simpleFactoryShouldPopulateDefaults() {
        AlarmMessage message = AlarmMessage.of("告警标题", List.of("line1", "line2"));

        assertThat(message.getTitle()).isEqualTo("告警标题");
        assertThat(message.getScene()).isEqualTo(AlarmScene.CODE_EXCEPTION);
        assertThat(message.getLevel()).isEqualTo(AlarmLevel.CRITICAL);
        assertThat(message.isAtAll()).isTrue();
        assertThat(message.isStructured()).isFalse();
        assertThat(message.getLines()).containsExactly("line1", "line2");
    }

    @Test
    void structuredMessageShouldFlagStructuredAndPreserveSections() {
        AlarmMessage message = AlarmMessage.builder()
                .title("分表巡检")
                .scene(AlarmScene.BIZ_RESOURCE)
                .level(AlarmLevel.WARNING)
                .overview(List.of(AlarmMessage.Field.of("数据库", "biz")))
                .sections(List.of(AlarmMessage.Section.ofItems("缺失表", List.of("t_202609"))))
                .build();

        assertThat(message.isStructured()).isTrue();
        assertThat(message.getScene()).isEqualTo(AlarmScene.BIZ_RESOURCE);
        assertThat(message.getOverview()).hasSize(1);
        assertThat(message.getSections()).hasSize(1);
    }

    @Test
    void sectionConstructorShouldNormalizeNullListsAndFilterNullElements() {
        AlarmMessage.Section nullLists = new AlarmMessage.Section("标题", null, null);
        assertThat(nullLists.getItems()).isEmpty();
        assertThat(nullLists.getFieldRows()).isEmpty();

        List<String> mutableItems = new ArrayList<>(Arrays.asList("item1", null, "item2"));
        List<AlarmMessage.Field> mutableRow = new ArrayList<>(Arrays.asList(null, AlarmMessage.Field.of("k", "v")));
        List<List<AlarmMessage.Field>> mutableRows = new ArrayList<>(Arrays.asList(null, List.of(), mutableRow));

        AlarmMessage.Section section = new AlarmMessage.Section("过滤空元素", mutableItems, mutableRows);
        mutableItems.add("mutated");
        mutableRow.add(AlarmMessage.Field.of("k2", "v2"));
        mutableRows.clear();

        assertThat(section.getItems()).containsExactly("item1", "item2");
        assertThat(section.getFieldRows()).hasSize(1);
        assertThat(section.getFieldRows().get(0)).containsExactly(AlarmMessage.Field.of("k", "v"));
        assertThatThrownBy(() -> section.getItems().add("x")).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> section.getFieldRows().add(List.of())).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> section.getFieldRows().get(0).add(AlarmMessage.Field.of("a", "b")))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void builderShouldDefensiveCopyFilterNullsAndDefaultNullSceneOrLevel() {
        List<String> mutableLines = new ArrayList<>(Arrays.asList("l1", null, "l2"));
        List<AlarmMessage.Field> mutableOverview = new ArrayList<>(Arrays.asList(null, AlarmMessage.Field.of("db", "biz")));
        List<AlarmMessage.Section> mutableSections = new ArrayList<>(
                Arrays.asList(null, AlarmMessage.Section.ofItems("s1", Arrays.asList("a", null))));

        AlarmMessage message = AlarmMessage.builder()
                .title("不可变测试")
                .scene(null)
                .level(null)
                .lines(mutableLines)
                .overview(mutableOverview)
                .sections(mutableSections)
                .build();

        mutableLines.add("mutated");
        mutableOverview.clear();
        mutableSections.clear();

        assertThat(message.getScene()).isEqualTo(AlarmScene.CODE_EXCEPTION);
        assertThat(message.getLevel()).isEqualTo(AlarmLevel.CRITICAL);
        assertThat(message.getLines()).containsExactly("l1", "l2");
        assertThat(message.getOverview()).containsExactly(AlarmMessage.Field.of("db", "biz"));
        assertThat(message.getSections()).hasSize(1);
        assertThat(message.getSections().get(0).getItems()).containsExactly("a");
        assertThatThrownBy(() -> message.getLines().add("x")).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> message.getOverview().add(AlarmMessage.Field.of("a", "b")))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> message.getSections().add(AlarmMessage.Section.heading("h")))
                .isInstanceOf(UnsupportedOperationException.class);

        AlarmMessage fromOfWithNulls = AlarmMessage.of("含空行", Arrays.asList("x", null, "y"));
        assertThat(fromOfWithNulls.getLines()).containsExactly("x", "y");
    }
}
