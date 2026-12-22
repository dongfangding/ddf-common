package com.ddf.boot.common.data.mysql.util;

import cn.hutool.core.convert.Convert;
import com.ddf.boot.common.api.model.common.request.PageRequest;
import com.ddf.boot.common.api.model.common.response.PageResult;
import com.ddf.boot.common.core.util.PageUtil;
import com.github.pagehelper.ISelect;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.function.Function;
import org.springframework.lang.Nullable;

/**
 * MyBatis PageHelper 分页工具类（由 {@link PageUtil} 拆出，避免向 {@code ddf-common-core} 回流 JDBC/MyBatis 依赖）。
 *
 * @author dongfang.ding
 * @version 1.0
 */
public final class PageHelperUtil {

    private PageHelperUtil() {
    }

    /**
     * 使用 PageHelper 分页，转换为自定义分页结果对象。
     */
    public static <E, R> PageResult<R> startPage(PageRequest pageRequest, ISelect select, @NotNull Class<E> poClazz) {
        return startPage(pageRequest, select, poClazz, null);
    }

    /**
     * 使用 PageHelper 分页，转换为自定义分页结果对象，并支持 PO → VO 自动转换。
     */
    @SuppressWarnings("unchecked")
    public static <E, R> PageResult<R> startPage(PageRequest pageRequest, ISelect select, @NotNull Class<E> poClazz,
            @Nullable Class<R> voClazz) {
        final PageInfo<E> pageInfo = PageHelper.startPage(pageRequest.getPageNumAdaptive(),
                pageRequest.getPageSizeAdaptive()).doSelectPageInfo(select);
        if (pageInfo.getSize() <= 0) {
            return new PageResult<>(pageInfo.getPageNum(), pageInfo.getPageSize(), pageInfo.getTotal());
        }
        if (voClazz == null || poClazz.getName().equals(voClazz.getName())) {
            List<R> rtnList = (List<R>) pageInfo.getList();
            return new PageResult<>(pageInfo.getPageNum(), pageInfo.getPageSize(), pageInfo.getTotal(), rtnList);
        }
        return new PageResult<>(pageInfo.getPageNum(), pageInfo.getPageSize(), pageInfo.getTotal(),
                Convert.toList(voClazz, pageInfo.getList()));
    }

    /**
     * 使用 PageHelper 分页，并通过自定义转换函数将实体列表映射为目标结果。
     */
    public static <E, R> PageResult<R> startPage(PageRequest pageRequest, ISelect select,
            Function<List<E>, List<R>> function) {
        final PageInfo<E> pageInfo = PageHelper.startPage(pageRequest.getPageNumAdaptive(),
                pageRequest.getPageSizeAdaptive()).doSelectPageInfo(select);
        if (pageInfo.getSize() <= 0) {
            return new PageResult<>(pageInfo.getPageNum(), pageInfo.getPageSize(), pageInfo.getTotal());
        }
        final PageResult<R> result = new PageResult<>(pageInfo.getPageNum(), pageInfo.getPageSize(),
                pageInfo.getTotal());
        result.setContent(function.apply(pageInfo.getList()));
        return result;
    }

    /**
     * 使用 PageHelper 分页，转换为自定义分页对象且不转换实体类型。
     */
    public static <E> PageResult<E> startPage(PageRequest pageRequest, ISelect select) {
        final PageInfo<E> pageInfo = PageHelper.startPage(pageRequest.getPageNumAdaptive(),
                pageRequest.getPageSizeAdaptive()).doSelectPageInfo(select);
        if (pageInfo.getSize() <= 0) {
            return new PageResult<>(pageInfo.getPageNum(), pageInfo.getPageSize(), pageInfo.getTotal());
        }
        return new PageResult<>(pageInfo.getPageNum(), pageInfo.getPageSize(), pageInfo.getTotal(), pageInfo.getList());
    }
}
