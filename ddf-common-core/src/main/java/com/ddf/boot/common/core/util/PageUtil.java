package com.ddf.boot.common.core.util;

import com.ddf.boot.common.api.model.common.request.PageRequest;
import com.ddf.boot.common.api.model.common.response.PageResult;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.function.Function;
import org.springframework.data.domain.Pageable;

/**
 * <p>通用分页工具类（不依赖 JDBC / MyBatis / PageHelper）。</p >
 * <p>MyBatis PageHelper 相关分页重载已迁出至 {@code ddf-common-data-mysql-starter} 的
 * {@code com.ddf.boot.common.data.mysql.util.PageHelperUtil}。</p>
 *
 * @author dongfang.ding
 * @version 1.0
 * @since 2021/02/21 22:43
 */
public class PageUtil {

    /**
     * 空分页
     *
     * @param <E> 元素泛型类型
     */
    public static <E> PageResult<E> empty(Integer pageNum, Integer pageSize) {
        return new PageResult<>(pageNum, pageSize);
    }

    /**
     * 空分页
     *
     * @param <E> 元素泛型类型
     * @param pageRequest 分页请求对象
     */
    public static <E> PageResult<E> empty(PageRequest pageRequest) {
        pageRequest.checkArgument();
        return new PageResult<>(pageRequest.getPageNumAdaptive(), pageRequest.getPageSizeAdaptive());
    }

    /**
     * 有数据的分页对象
     *
     * @param pageRequest 分页请求对象
     * @param total total参数
     * @param content 内容
     * @param <E> 元素泛型类型
     */
    public static <E> PageResult<E> ofPageRequest(PageRequest pageRequest, long total, List<E> content) {
        pageRequest.checkArgument();
        if (pageRequest.isUnPaged()) {
            return new PageResult<>(pageRequest.getPageNumAdaptive(), total, total, content);
        }
        return new PageResult<>(pageRequest.getPageNumAdaptive(), pageRequest.getPageSizeAdaptive(), total, content);
    }

    /**
     * 由一个db查询出来的分页对象转换为自定义响应对象
     * <pre>
     * final PageResult<SysRole> result = sysRoleService.pageList(request);
     * if (result.isEmpty()) {
     *    return PageUtil.empty();
     * }
     * final PageResult<SysRoleDTO> responsePageResult = PageUtil.convertPageResult(
     *          result, SysRoleConvertMapper.INSTANCE::convert);
     * </pre>
     *
     * @param pageResult 分页结果对象
     * @param function function参数
     * @param <E> 元素泛型类型
     * @param <R> 返回值泛型类型
     */
    public static <E, R> PageResult<R> convertPageResult(PageResult<E> pageResult,
            Function<List<E>, List<R>> function) {
        final PageResult<R> result = new PageResult<>(pageResult.getPageNum(), pageResult.getPageSize(),
                pageResult.getTotal());
        result.setContent(function.apply(pageResult.getContent()));
        return result;
    }

    /**
     * 构造基于spring-data基本分页对象
     *
     * @param pageRequest 分页请求对象
     */
    public static Pageable toSpringData(PageRequest pageRequest) {
        pageRequest.checkArgument();
        if (pageRequest.isUnPaged()) {
            return Pageable.unpaged();
        }
        // spring-data的分页从0开始
        return org.springframework.data.domain.PageRequest.of((int) pageRequest.getPageNumAdaptive() - 1,
                (int) pageRequest.getPageSizeAdaptive());
    }

    /**
     * 从spring-data分页结果对象转换为自定义分页结果对象
     *
     * @param page 分页参数
     * @param <E> 元素泛型类型
     */
    public static <E> PageResult<E> convertFromSpringData(@NotNull org.springframework.data.domain.Page<E> page) {
        final PageResult<E> result = new PageResult<E>(page.getNumber(), page.getSize(), page.getTotalElements());
        result.setContent(page.getContent());
        return result;
    }
}
