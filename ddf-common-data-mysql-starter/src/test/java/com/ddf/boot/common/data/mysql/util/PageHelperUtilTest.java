package com.ddf.boot.common.data.mysql.util;

import com.ddf.boot.common.api.model.common.request.PageRequest;
import com.ddf.boot.common.api.model.common.response.PageResult;
import com.github.pagehelper.ISelect;
import com.github.pagehelper.Page;
import com.github.pagehelper.PageHelper;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link PageHelperUtil} 纯内存单元测试（直接利用 PageHelper 本地线程 Page，零数据库与静态 Mock 依赖）。
 */
class PageHelperUtilTest {

    @AfterEach
    void clearThreadLocal() {
        PageHelper.clearPage();
    }

    @Test
    @DisplayName("查询为空时应返回空 PageResult")
    void shouldReturnEmptyPageWhenNoRecordsFound() {
        PageRequest request = PageRequest.DefaultPageRequest.of(2, 15);
        ISelect emptySelect = () -> {
            Page<Object> localPage = PageHelper.getLocalPage();
            localPage.setTotal(0L);
        };

        PageResult<String> result = PageHelperUtil.startPage(request, emptySelect);
        assertTrue(result.isEmpty());
        assertEquals(2, result.getPageNum());
        assertEquals(15, result.getPageSize());
    }

    @Test
    @DisplayName("应支持不转换、自定义函数转换及 PO->VO 转换")
    void shouldConvertPageInfoAcrossAllOverloads() {
        PageRequest request = PageRequest.DefaultPageRequest.of(1, 10);
        ISelect select = () -> {
            Page<String> localPage = PageHelper.getLocalPage();
            localPage.add("1");
            localPage.add("2");
            localPage.setTotal(25L);
        };

        PageResult<String> raw = PageHelperUtil.startPage(request, select);
        assertEquals(25L, raw.getTotal());
        assertEquals(List.of("1", "2"), raw.getContent());

        PageResult<Integer> mapped = PageHelperUtil.startPage(request, select,
                (List<String> list) -> list.stream().map(Integer::valueOf).toList());
        assertEquals(List.of(1, 2), mapped.getContent());

        PageResult<Integer> converted = PageHelperUtil.startPage(request, select, String.class, Integer.class);
        assertEquals(List.of(1, 2), converted.getContent());

        PageResult<String> sameClass = PageHelperUtil.startPage(request, select, String.class);
        assertEquals(List.of("1", "2"), sameClass.getContent());
    }
}
